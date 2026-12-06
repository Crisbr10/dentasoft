# M02 · Identidad, usuarios y roles

**Objetivo**: que el personal entre con Keycloak (con doble factor), trabaje en una o varias clínicas y solo pueda hacer lo que su rol permite en cada una.
**Depende de**: M01
**Paquete backend**: `identity` · **Frontend**: `core/auth`, `features/users`, `features/settings`

## Alcance

- Realm de Keycloak versionado, Spring Security como Resource Server.
- Usuarios, membresías por clínica y roles; profesionales.
- Login en el frontend, selector de clínica y guardias por rol.

## Roles

| Rol | Ámbito | Puede |
| --- | --- | --- |
| `PLATFORM_ADMIN` | Plataforma | Crear y suspender clínicas. No ve datos clínicos |
| `ADMIN_CLINICA` | Clínica | Configuración, usuarios y roles de su clínica, todo lo demás |
| `ODONTOLOGO` | Clínica | Pacientes, odontograma, planes, notas clínicas, presupuestos |
| `HIGIENISTA` | Clínica | Pacientes, odontograma (registro), notas propias |
| `RECEPCION` | Clínica | Pacientes (datos administrativos), agenda, documentos, envío de firmas |
| `FACTURACION` | Clínica | Presupuestos y, más adelante, facturas |

La matriz detallada de permisos por endpoint se mantiene en este fichero a medida que se crean los módulos.

## Modelo de datos

| Tabla | Campos principales |
| --- | --- |
| `user_account` | `id`, `keycloak_user_id`, `email`, `full_name`, `status` (global, sin `tenant_id`) |
| `clinic_membership` | `tenant_id`, `user_id`, `role`, `active` |
| `practitioner_role` | `tenant_id`, `user_id` (opcional: un colaborador externo no tiene cuenta), `display_name`, `specialty` (área clínica), `license_province` y `license_number` (nº de colegiado), `agenda_color`, `status` (FHIR PractitionerRole, ADR 0017) |

## Tareas

### M02-T01 · Realm de Keycloak versionado

- **Estado**: hecho
- **Depende de**: M00-T03
- **Descripción**: realm `dentasoft` con cliente público `dentasoft-web` (PKCE S256), scope `dentasoft-api` con audiencia, organizaciones activadas, OTP obligatorio, protección contra fuerza bruta, política de contraseñas y SMTP a Mailpit; exportado a `infra/keycloak/realm-dentasoft.json` e importado al arrancar. Redirect URIs, orígenes web y SMTP se parametrizan con variables de entorno (ADR 0006).
- **Criterios de aceptación**:
  - [x] `docker compose up` deja el realm listo sin pasos manuales
  - [x] El fichero exportado no contiene contraseñas de usuarios reales
  - [x] Usuarios de prueba (inventados) documentados para local
  - [x] Ningún dominio escrito en el JSON del realm: redirect URIs y orígenes salen de variables

### M02-T02 · Spring Security como Resource Server

- **Estado**: hecho
- **Depende de**: M02-T01, M00-T08
- **Descripción**: cadena de seguridad sin estado que valida el JWT de Keycloak (emisor y audiencia `dentasoft-api`), con CORS por variable y rutas públicas mínimas (health, liveness y readiness). Las rutas de webhooks se abren con el primer webhook (M07-T04), no antes. `/api/v1/clinic/**` sigue cerrada con `denyAll` hasta M02-T04, que fija la clínica activa.
- **Criterios de aceptación**:
  - [x] Token de otra audiencia o caducado → 401
  - [x] Tests con tokens generados en el test, sin Keycloak real
  - [x] El emisor sale de `dentasoft.urls.auth` y el realm; la audiencia `dentasoft-api` se exige; solo RS256 (se rechazan `none` y HS256, también firmado con la clave pública); `exp` obligatorio con 30 s de tolerancia; `sub` debe ser un UUID
  - [x] `jwk-set-uri` explícito: la aplicación arranca aunque Keycloak no responda, y con el JWKS colgado la petición da 401 en segundos (2 s de conexión y 3 s de lectura)
  - [x] `typ: Bearer` obligatorio: un ID token o un refresh token dan 401
  - [x] El límite anónimo por IP se aplica antes de Spring Security y cuenta también los 401: muchas peticiones con un token falso desde la misma IP acaban en 429 sin validar la firma, también en paralelo
  - [x] El 401 lleva `X-Request-Id` y el fallo del JWKS se registra sin datos del token
  - [x] 401 sin token, caducado, de otra audiencia, de otro emisor, firmado con otra clave, con `alg: none` y con HS256; 401 y 403 con `ProblemDetail` que no dice por qué se rechazó el token
  - [x] `realm_access.roles` → `ROLE_PLATFORM_ADMIN`; `/api/v1/platform/**` solo para `PLATFORM_ADMIN`
  - [x] `CurrentActor` registra `USER` con el `sub`; `created_by`/`updated_by` y el `actor_id` de las entradas `PLATFORM` guardan ese `sub`
  - [x] CORS sin credenciales, con los orígenes exactos de la variable y solo los métodos y cabeceras que usa la API
  - [x] Rutas públicas: solo health, liveness y readiness, y `/v3/api-docs/**` y `/swagger-ui/**` mientras `springdoc.api-docs.enabled` esté activo; test de que fuera del perfil local no devuelven la documentación
- **Nota**: el criterio «una clínica suspendida no puede ser la clínica activa» se ha movido a M02-T04, que es la tarea que fija la clínica activa a partir de la petición y valida la membresía.

### M02-T03 · Usuarios y membresías

- **Estado**: hecho
- **Depende de**: M02-T02, M01-T02
- **Descripción**: `user_account` creado en el primer acceso a partir del token, `clinic_membership` con rol por clínica y endpoint `/api/v1/me` con las clínicas y roles del usuario.
- **Criterios de aceptación**:
  - [x] Un usuario puede pertenecer a varias clínicas con roles distintos
  - [x] Un usuario sin membresías activas no puede operar: `/me` no le devuelve ninguna clínica y RLS no le deja leer clínicas ni membresías; el 403 al elegir una clínica es de M02-T04
- **Decisiones** (ADR 0015):
  - `user_account` solo guarda el `sub` como `id`, el estado y las fechas.
  - Cada transacción con usuario fija `app.user_id`. Las políticas `user_isolation`, `own_memberships` y `member_select` solo dejan ver al usuario lo suyo.
  - Un enumerado `ClinicRole` cerrado, con un rol por clínica (varios desde M02-T13). No hay endpoint de alta de membresías.
  - `GET /api/v1/me` devuelve las membresías activas del usuario, con el rol y si la clínica está suspendida.
  - Un lote lanzado desde una petición se audita como el usuario que lo lanzó.
- **Nota**: desde M02-T02 el registro de auditoría guarda `USER` con el `sub` del token, y los procesos sin usuario (`ClinicBatch`, listeners con `ClinicTransactions`, M01-T08) siguen registrándose como `SYSTEM`: sin usuario autenticado, `SYSTEM`. Una autenticación que no sea de token se rechaza en lugar de registrarse como `SYSTEM` (`shared.CurrentUser`). Si se permite lanzar un lote desde una petición con usuario (por ejemplo, un `PLATFORM_ADMIN`), aquí se decide si se audita como ese usuario o como `SYSTEM`; en el segundo caso, `ClinicTransactions` tendrá que fijar el actor o limpiar el `SecurityContext`.

### M02-T04 · Filtro de clínica activa

- **Estado**: hecho
- **Depende de**: M02-T03, M01-T03
- **Descripción**: `TenantFilter` que lee `X-Clinic-Id`, comprueba la membresía activa y que la clínica no esté suspendida, fija el `TenantContext` y convierte el rol de clínica en autoridades de Spring.
- **Criterios de aceptación**:
  - [x] Clínica ajena o suspendida → 403
  - [x] Una clínica suspendida no puede ser la clínica activa (403 con ProblemDetail) y hay un test que lo comprueba (criterio movido desde M02-T02)
  - [x] `@PreAuthorize("hasRole('ODONTOLOGO')")` funciona con el rol de la clínica activa
  - [x] Test de que no se puede cambiar de clínica a mitad de petición
- **Decisiones** (ADR 0015):
  - El filtro es `identity.internal.ActiveClinicFilter`. Corre después de Spring Security y del alta del usuario, solo en `/api/v1/clinic/**`.
  - Comprueba en cada petición, sin caché, la membresía activa, la cuenta `ACTIVE` y la clínica no suspendida. Lo hace en una transacción de solo lectura propia, en `dentasoft_app` con `app.user_id`, antes de fijar el `TenantContext`.
  - Sin `X-Clinic-Id`, con la cabecera repetida o con un valor que no es un UUID: 400.
  - Clínica inexistente, ajena o suspendida, membresía inactiva, cuenta desactivada o `PLATFORM_ADMIN` sin membresía: el mismo 403, registrado en el log solo con ids. El limitador por usuario cuenta estos intentos.
  - `ROLE_<rol>` se añade a las autoridades del token solo durante la petición. Los roles de clínica solo valen con `@PreAuthorize`, no en reglas por URL.
  - Ningún endpoint responde de forma asíncrona (`NoAsyncEndpointsTests`).

### M02-T05 · Gestión de usuarios de la clínica

- **Estado**: hecho
- **Depende de**: M02-T04
- **Descripción**: `ADMIN_CLINICA` invita usuarios (creación en Keycloak con la Admin API, alta en la organización y email de bienvenida), cambia roles y desactiva membresías.
- **Criterios de aceptación**:
  - [x] Credenciales de la Admin API solo por variables de entorno y con permisos mínimos
  - [x] Desactivar una membresía impide el acceso a esa clínica de inmediato
  - [x] Cada cambio queda en `audit_log`
- **Notas** (decisiones en el ADR 0016):
  - **Endpoints**, todos bajo `/api/v1/clinic/users` y solo para `ADMIN_CLINICA`:
    - `GET` lista, con un máximo de 50 por página;
    - `POST /invitations`, que responde `202` sin cuerpo en todos los casos;
    - `POST /{id}/invitation` reenvía la invitación;
    - `PUT /{id}/role` cambia el rol;
    - `POST /{id}/deactivation` desactiva la membresía.
  - **Aceptación**: la invitación queda pendiente hasta que la persona la acepta, con `GET /api/v1/me` (`invitations`) y `POST /api/v1/me/invitations/{id}/acceptance` (V009).
  - **FK de `user_account`**: se mantiene. V008 añade la política `invited_insert` y la función `create_invited_user_account`.
  - **Cuenta de servicio**: `dentasoft-backend`, limitada con FGAP v2 al grupo `clinic-users`. #136 lo comprobará en la CI.
  - **Reglas del servicio**:
    - nadie cambia su propio rol ni se desactiva;
    - los cambios bloquean las membresías de administrador y comprueban que quien hace el cambio sigue siéndolo, así que nunca se queda una clínica sin `ADMIN_CLINICA`.
  - **Pendiente**: una cuenta `DISABLED` todavía lee sus clínicas por SQL (`member_select` no mira `user_account.status`). Se decide cuando exista la forma de desactivar cuentas.

### M02-T06 · Profesionales

- **Estado**: hecho
- **Depende de**: M02-T05
- **Descripción**: ficha de profesional (número de colegiado, especialidad, color en la agenda) enlazada al usuario.
- **Criterios de aceptación**:
  - [x] CRUD con test de aislamiento
  - [x] Un profesional desactivado no aparece para nuevas citas
- **Notas** (decisiones en el ADR 0017):
  - **Modelo**: tabla `practitioner_role` (FHIR PractitionerRole), una ficha por clínica, con `display_name` escrito por la clínica. En los textos visibles el campo se llama «área clínica», no «especialidad».
  - **Endpoints**: bajo `/api/v1/clinic/practitioner-roles`. Los gestiona solo `ADMIN_CLINICA` y los lee cualquier rol de la clínica.
  - **Usuario**: opcional, para colaboradores externos sin cuenta. Si se enlaza, debe ser `ODONTOLOGO` o `HIGIENISTA` de la clínica, y no cambia una vez fijado. Desactivar la membresía, o quitarle el rol clínico, desactiva la ficha.
  - **Para M06**: `ActivePractitioners` (`list`, `requireActive` con bloqueo `FOR SHARE`, `describe`). Exige un usuario: los procesos sin usuario (M07) tendrán que decidir cómo usarlo.

### M02-T07 · Login y sesión en el frontend

- **Estado**: hecho
- **Depende de**: M02-T03, M00-T05
- **Descripción**: `angular-auth-oidc-client` con código + PKCE y renovación de token, interceptor que añade `Authorization` y `X-Clinic-Id` solo a la API, selector de clínica tras el login, guardias por rol y menú según permisos.
- **Criterios de aceptación**:
  - [x] Cerrar sesión cierra también la sesión de Keycloak
  - [x] Los tokens no se guardan en `localStorage`
  - [x] Renovación del token con refresh token, sin iframes de Keycloak (`silentRenew` sin iframe y sin `checkSession`), para no abrir `frame-src` en la CSP; si hiciera falta un iframe, se documenta y se añade el origen de Keycloak solo a `frame-src`
  - [x] Cambiar de clínica recarga los datos de la nueva clínica

### M02-T08 · Pantallas de administración

- **Estado**: hecho
- **Depende de**: M02-T05, M02-T06, M02-T09, M02-T11, M01-T05
- **Descripción**: pantallas para `PLATFORM_ADMIN` (clínicas, con la invitación del primer administrador de M02-T11 y la corrección de los datos fiscales de M01-T11) y, dentro del apartado de Configuración (M02-T09), para `ADMIN_CLINICA` (usuarios, roles y profesionales), con el cliente generado (`pnpm api:gen`). Los gabinetes no entran: son de la sección «Clínica» (M01-T10).
- **Criterios de aceptación**:
  - [x] Textos con Transloco y formularios validados
  - [x] Flujo completo: crear clínica → invitar administrador → el administrador invita a un odontólogo. Se cubre con tests de componentes y con el test de integración del backend de M02-T11, y se comprueba a mano en local (anotado en el PR). El test de extremo a extremo es M03-T07.
- **Notas**:
  - **Pantallas**: `/configuracion/plataforma` (`features/platform`), `/configuracion/usuarios` (`features/clinic-users`) y `/configuracion/profesionales` (`features/practitioners`, de solo lectura para los roles con acceso `VIEW`).
  - **Datos fiscales**: el CIF, NIF o NIE se valida y se normaliza en el formulario como en el backend (`shared/forms/tax-id.ts`, con los mismos casos que `SpanishTaxIdTests`).
  - **OpenAPI**: los dos `ClinicDetails` se publican como `PlatformClinicDetails` y `ClinicConfigurationDetails` (`ApiDocsLocalProfileTests`).
  - **Errores**: los formularios y las acciones muestran el `ProblemDetail` del backend, que ya viene traducido; los endpoints sin cuerpo lo reciben como texto y `toSaveFailure` lo interpreta.
  - **Comprobación a mano** (2026-11-28, anotada en el PR #157): el flujo completo, con la aceptación en Mailpit, contraseña y OTP de la administradora y del odontólogo, funcionó sin fallos. Los emails genéricos de Keycloak quedan para #161.
  - **Orden de las listas**: el cliente generado codifica dos veces la coma de `sort` (#160), así que las listas usan el orden por defecto del backend.

### M02-T09 · Apartado de Configuración

- **Estado**: hecho
- **Depende de**: M02-T07, M01-T06
- **Descripción**: marco del apartado de Configuración (ver `configuracion.md`): ruta `/configuracion` con menú de secciones filtrado por rol, guardias por sección, patrón común de formulario (guardar, descartar, validación del servidor) y componente para secretos de solo escritura. En el backend, endpoint que devuelve las secciones visibles para el usuario y auditoría de cambios de configuración.
- **Criterios de aceptación**:
  - [x] Cada rol ve exactamente las secciones de la matriz de `configuracion.md` (test por rol)
  - [x] Acceder por URL a una sección no permitida → página de «sin acceso» y 403 en la API
  - [x] Las rutas de las secciones Clínica (con los gabinetes), Usuarios y roles y Profesionales quedan creadas en el apartado; sus pantallas las añaden M01-T10 y M02-T08
- **Notas**:
  - **Catálogo**: `ConfigurationSection` (raíz de `identity`) con la matriz de `configuracion.md` para las secciones que existen; cada tarea que añade una sección añade su fila y la de `ConfigurationSectionTests`.
  - **Endpoints**: `GET /api/v1/clinic/configuration/sections` (rol de la clínica activa) y `GET /api/v1/platform/configuration/sections` (`PLATFORM_ADMIN`, sin clínica).
  - **Frontend**: `/configuracion` con una ruta por sección y `/configuracion/sin-acceso`; `/plataforma` redirige a `/configuracion/plataforma`. Patrón de formulario y campo de secretos en `src/app/shared/forms/`.
  - **Secretos**: solo «configurado» o «sin configurar», con cuándo y quién lo cambió; nunca ningún carácter del valor.

### M02-T10 · Preferencias personales

- **Estado**: hecho
- **Depende de**: M02-T09
- **Descripción**: preferencias de cada usuario (idioma de la interfaz, vista de agenda por defecto, profesional o gabinete por defecto) guardadas en el backend y aplicadas al iniciar sesión. El odontólogo también cambia aquí el color de su propia ficha de profesional en la agenda (de M02-T06 solo la gestiona `ADMIN_CLINICA`).
- **Criterios de aceptación**:
  - [x] Las preferencias siguen al usuario en cualquier navegador
  - [x] Valores por defecto de la clínica cuando el usuario no ha elegido

### M02-T11 · Invitación del primer administrador de una clínica

- **Estado**: hecho
- **Depende de**: M02-T05, M01-T05
- **Descripción**: una clínica recién creada no tiene miembros, y V010 exige que quien invita sea un `ADMIN_CLINICA` aceptado de la clínica, así que nadie puede invitar a su primer administrador. `PLATFORM_ADMIN` lo invita desde `/api/v1/platform/clinics/{id}/...`, y puede reenviar o cancelar esa invitación. El módulo `platform` lo pide a través de la API pública de `identity`, nunca de sus clases internas ni de `KeycloakAdmin`. Migración nueva y ADR 0018 con el diseño de permisos (con qué rol de base de datos se crea la membresía, sin abrir la política `invited_insert`).
- **Criterios de aceptación**:
  - [x] Solo `PLATFORM_ADMIN`, y solo mientras la clínica no tenga ningún `ADMIN_CLINICA`. La base de datos impone esta regla, no solo el servicio: dos peticiones a la vez no crean dos «primeros» administradores (test de concurrencia)
  - [x] Cuentan las invitaciones pendientes: si ya hay una invitación pendiente de administrador, la plataforma no puede crear otra; tiene que reenviarla o cancelarla
  - [x] Cada invitación, reenvío y cancelación queda en `audit_log` con actor `PLATFORM`
  - [x] Test de integración del backend del flujo completo: crear clínica → invitar administrador → aceptar → el administrador invita a un odontólogo
- **Notas**:
  - **Permisos**: V013 y ADR 0018. `dentasoft_platform` crea la cuenta y la membresía pendiente, la cancela o la reactiva; nunca escribe `accepted_at` ni `role`. El trigger `platform_first_admin` bloquea la clínica y rechaza un segundo administrador activo, aceptado o pendiente, y la cancelación de las invitaciones de una clínica que ya tiene administrador. Las políticas restrictivas `platform_without_clinic` y `platform_insert_check` impiden que `tenant_isolation` y `user_isolation` amplíen lo que puede hacer la plataforma.
  - **Endpoints**: `GET /api/v1/platform/clinics/{id}/admin-invitation` (estado `NONE`, `PENDING` o `ACCEPTED`, con `invitedAt` y `acceptedAt`; sin nombre ni email), `POST /api/v1/platform/clinics/{id}/admin-invitation` (202), `…/admin-invitation/resend` (202) y `…/admin-invitation/cancellation` (204). 409 si la clínica ya tiene administrador o invitación pendiente; 404 si no hay invitación pendiente.
  - **Keycloak**: a través de `identity.FirstAdminInvitees`, con la misma cuota diaria de invitaciones de la clínica.

### M02-T12 · OTP opcional en el entorno local

- **Estado**: hecho
- **Depende de**: M02-T01, M02-T05
- **Descripción**: en el entorno local, el login y las invitaciones no piden el OTP, para no escribirlo en cada prueba. En pruebas y producción sigue siendo obligatorio. El realm versionado (`realm-dentasoft.json`) no cambia: el cambio se aplica solo al Keycloak local con un script de `infra/keycloak/local/` y, en el backend, con una propiedad que solo desactiva el perfil `local`.
- **Criterios de aceptación**:
  - [x] `realm-dentasoft.json` sigue exigiendo el OTP y `KeycloakRealmFileTests` sigue comprobándolo
  - [x] Script `infra/keycloak/local/otp-local.sh off|on|status` con `kcadm`: `off` desactiva el paso del OTP del login y la acción obligatoria `CONFIGURE_TOTP` del realm local; `on` vuelve a activar las dos; `status` muestra las dos. Se niega a actuar si el Keycloak no es el de `compose.local.yml`, y no se monta ni se ejecuta fuera de él
  - [x] Propiedad `dentasoft.keycloak-admin.invitation-configure-otp`, `true` por defecto, que decide si las invitaciones piden `CONFIGURE_TOTP`; solo `application-local.yml` la pone a `false`. Test de que, sin el perfil `local`, se sigue pidiendo
  - [x] El backend no arranca si la propiedad es `false` y `local` no es el único perfil (ni con `staging`, `prod`, `test` u otro junto a `local`), con test
  - [x] `infra/README.md` explica qué hace, cómo aplicarlo y cómo volver a activar el OTP en local
  - [x] Comprobado a mano en local: `admin@clinica-norte.test` entra solo con la contraseña
- **Notas**:
  - **Script**: `otp-local.sh` envía la prioridad actual del paso del OTP, porque Keycloak 26 la pone a 0 si falta, y entonces el OTP va antes que la contraseña y ningún login funciona. No cambia nada si el orden del flujo no es el esperado. Ver `infra/README.md` («Login sin OTP (solo local)»).
  - **Perfiles**: cuentan los activos o, si no hay ninguno, los de `spring.profiles.default`, también los añadidos con `spring.profiles.include` (`InvitationOtpConfigurationTests`). Ninguna configuración que tenga que arrancar (tests de integración, `spring-boot:run`, el servicio `app` de Compose) combina `local` con otro perfil; solo lo hacen los tests que comprueban que entonces no arranca.
  - **Comprobación a mano** (2026-11-28, Keycloak 26.8.2):
    - Con `off`, `admin@clinica-norte.test` y un usuario temporal con `CONFIGURE_TOTP` pendiente entran solo con la contraseña.
    - Con `on`, se les pide el código o configurar el OTP.
    - Se comprobó con el flujo de código de autorización con PKCE. El Keycloak local queda en `off`.

### M02-T13 · Varios roles por clínica

- **Estado**: pendiente
- **Depende de**: M02-T05, M02-T08, M04-T02
- **Descripción**: un miembro de una clínica puede tener a la vez varios roles de clínica, como el dueño dentista, que es `ADMIN_CLINICA` y `ODONTOLOGO`. Hoy `clinic_membership` guarda un solo rol (`UNIQUE (tenant_id, user_id)`, ADR 0015), y M04-T02 da acceso a los datos clínicos solo a `ODONTOLOGO` e `HIGIENISTA`, así que un `ADMIN_CLINICA` dentista no puede ver antecedentes ni alergias. Cambia ADR 0015, el modelo de membresía con una migración nueva y `ActiveClinicFilter`, que añadirá una autoridad por rol.
- **Criterios de aceptación**:
  - [ ] Las invitaciones y la gestión de miembros asignan uno o varios roles
  - [ ] Se revisan las reglas que hoy dependen de un solo rol, por ejemplo que no se pueda quitar el último `ADMIN_CLINICA` de una clínica
  - [ ] Las auditorías de cambio de rol registran el conjunto de roles anterior y el nuevo
  - [ ] Tests de que un usuario con `ADMIN_CLINICA` y `ODONTOLOGO` ve los datos clínicos de un paciente y uno con solo `ADMIN_CLINICA` no
- **Notas**:
  - **Plazo**: tiene que estar hecha antes de M13, porque sin ella el dueño dentista de una clínica real no podría trabajar.
