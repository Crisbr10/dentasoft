# Instrucciones para agentes de código — Dentasoft

Este fichero lo leen los agentes de código (Claude Code, Copilot, Gemini…) y cualquier persona que se incorpore al proyecto. Las reglas marcadas como **obligatorio** no se negocian: si una tarea parece exigir saltárselas, para y pregunta.

## Qué es Dentasoft

SaaS multi-clínica de gestión para clínicas dentales: pacientes, agenda, odontograma 3D, catálogo y planificación de tratamientos, presupuestos, documentos, firma en tablet y notificaciones por email y WhatsApp. Trata **datos de salud** (categoría especial del RGPD): la seguridad y el aislamiento entre clínicas son requisitos funcionales, no extras.

## Antes de empezar cualquier trabajo

1. Lee `docs/plan/README.md` y el fichero del módulo de la tarea (`docs/plan/Mxx-*.md`).
2. Trabaja **una tarea cada vez**, identificada por su ID (`M04-T02`). No adelantes trabajo de otras tareas.
3. Si la tarea no está clara o contradice un ADR (`docs/adr/`), pregunta antes de escribir código.

## Stack

| Capa | Tecnología |
| --- | --- |
| Backend | Java 25, Spring Boot 4, Spring Modulith, Spring Security (OAuth2 Resource Server), Spring Data JPA, Flyway, Maven Wrapper |
| Base de datos | PostgreSQL (imagen con `pgvector`), Row Level Security por clínica |
| Identidad | Keycloak (realm `dentasoft`, organizaciones = clínicas) |
| Caché y colas | Redis |
| Ficheros | S3 compatible (SeaweedFS en local, ver ADR 0007) con AWS SDK v2 |
| Email | SMTP: Mailpit en local, Resend en pruebas y producción |
| WhatsApp | WhatsApp Cloud API de Meta |
| Frontend | Angular 22 (standalone + signals), Angular Material y CDK, Transloco (i18n), pnpm |
| Tablet de firma | Expo (React Native) en `mobile/` |
| Contenedores | Docker y Docker Compose, preparados para Kubernetes |

## Estructura del repositorio

```text
backend/    Spring Boot (paquete raíz app.dentasoft)
frontend/   Angular (src/app/core, shared, api, features)
mobile/     App Expo de firma en tablet
e2e/        Tests de extremo a extremo con Playwright (ver e2e/README.md)
infra/      Docker Compose, Keycloak, PostgreSQL
docs/adr/   Decisiones de arquitectura
docs/plan/  Plan por módulos y tareas
docs/guia/  Guía de uso para las clínicas (ver docs/guia/README.md)
scripts/    Utilidades (sincronizar tareas con GitHub Issues…)
```

## Comandos (Windows, PowerShell)

```powershell
# Servicios locales (la primera vez: Copy-Item .env.example .env; ver infra/README.md)
cd infra; docker compose -f compose.yml -f compose.local.yml up -d --wait

# Backend
cd backend; .\mvnw.cmd verify          # compila, pasa todos los tests y comprueba el formato
cd backend; .\mvnw.cmd spotless:apply   # corrige el formato Java (palantir-java-format)
cd backend; .\mvnw.cmd spring-boot:run  # arranca en http://localhost:8080
.\scripts\run-backend.ps1               # lo mismo, con las variables de infra/.env (sin mostrarlas; ver backend/README.md)

# Frontend
cd frontend; pnpm install; pnpm start   # http://localhost:4200
cd frontend; pnpm lint; pnpm test --watch=false; pnpm build
cd frontend; pnpm format                # aplica Prettier (pnpm format:check solo comprueba)
cd frontend; pnpm api:gen               # regenera el cliente desde el OpenAPI del backend (con el backend arrancado)

# Tests de extremo a extremo (Git Bash; ver e2e/README.md)
bash infra/e2e/stack.sh up; bash infra/e2e/stack.sh test; bash infra/e2e/stack.sh down
bash infra/e2e/stack.sh guia            # con la pila levantada, rehace las capturas de la guía de uso
```

## Reglas obligatorias

### Multi-clínica y acceso a datos

- **Obligatorio**: toda tabla de negocio tiene `tenant_id uuid NOT NULL`, índice que empieza por `tenant_id`, `ENABLE` + `FORCE ROW LEVEL SECURITY` y la política `tenant_isolation`. Las entidades extienden `TenantScopedEntity`. La única excepción es el módulo `platform`: la administración de clínicas de `PLATFORM_ADMIN` usa su propio rol de base de datos y su propia unidad de persistencia, sin datos clínicos (ADR 0011). Ningún otro módulo los usa. La tabla `event_publication` de Spring Modulith tampoco lleva `tenant_id` (ADR 0038): por eso un evento (`ApplicationEventPublisher`) solo lleva identificadores, nunca datos personales ni clínicos. Las tablas de un usuario y no de una clínica (`user_account`) se aíslan por usuario con `enable_user_isolation` (`app.user_id`, ADR 0015). Una invitación crea la cuenta de otro usuario solo con `create_invited_user_account` (V008, ADR 0016).
- **Obligatorio**: la clínica activa sale del `TenantContext`, nunca de un parámetro, cuerpo de petición o ruta sin validar contra la membresía del usuario.
- Los endpoints con datos de una clínica van bajo `/api/v1/clinic/**`. Allí, la cabecera `X-Clinic-Id` indica la clínica, y `ActiveClinicFilter` la comprueba contra la membresía en cada petición y fija el `TenantContext` (ADR 0015).
- **Obligatorio**: ningún endpoint responde de forma asíncrona (`DeferredResult`, `Callable`, `CompletableFuture`, `SseEmitter`…). La clínica activa y el usuario no pasan a otros hilos. `NoAsyncEndpointsTests` lo verifica.
- **Obligatorio**: cada módulo con datos tiene un test de aislamiento (la clínica A no lee ni modifica datos de la clínica B) con Testcontainers: una subclase de `TenantIsolationTest<Entidad>` por cada entidad que extiende `TenantScopedEntity` (ver su Javadoc y el ejemplo `TenancyTestRecordIsolationTests`). `TenantIsolationCoverageTests` falla si alguna no la tiene.
- Los procesos sin usuario (jobs, webhooks) fijan la clínica explícitamente antes de tocar datos.

### Seguridad

- **Obligatorio**: nada de SQL concatenado. JPA, Spring Data o `JdbcClient` con parámetros.
- **Obligatorio**: validación con Bean Validation en todos los DTO de entrada; autorización con `@PreAuthorize` en los servicios.
  - Los roles de clínica (`ADMIN_CLINICA`, `ODONTOLOGO`…) solo valen en `@PreAuthorize`. Se añaden después de la autorización de Spring Security, así que una regla por URL (`requestMatchers(…).hasRole(…)`) nunca los ve. Las cadenas de seguridad solo piden un usuario autenticado, o `PLATFORM_ADMIN` en la API de plataforma (ADR 0015).
- **Obligatorio**: la Admin API de Keycloak solo se usa con la cuenta de servicio `dentasoft-backend` (`identity.internal.keycloak.KeycloakAdmin`). Esa cuenta está limitada con permisos finos de administración (FGAP v2) al grupo `clinic-users` (ADR 0016).
  - Nunca se le añaden `manage-users`, `view-users` ni otros roles de `realm-management`: con ellos podría asignar `PLATFORM_ADMIN`. `KeycloakRealmFileTests` lo verifica.
  - Los usuarios de clínica se crean en `clinic-users`. Los administradores de plataforma nunca están en ese grupo.
- **Obligatorio**: ningún secreto en el código, en tests ni en ejemplos. Solo variables de entorno; en el repo, solo `.env.example` con valores falsos.
- **Obligatorio**: nada de dominios fijos. Ningún dominio ni URL pública en el código ni en `application*.yml` fuera del perfil `local`: el dominio actual es temporal. Las URLs salen de `dentasoft.urls.app`, `dentasoft.urls.api` y `dentasoft.urls.auth` (variables `DENTASOFT_URLS_APP`, `DENTASOFT_URLS_API` y `DENTASOFT_URLS_AUTH`), y los orígenes CORS de `dentasoft.cors.allowed-origins` (`DENTASOFT_CORS_ALLOWED_ORIGINS`). `NoHardcodedUrlsTests` lo verifica. En los tests, usa dominios reservados `.test`. Lo mismo en el frontend (URL desde variables de build), en el realm de Keycloak (variables) y en la app móvil (URL recibida al emparejar). Ver ADR 0006 y `docs/operaciones/cambio-de-dominio.md`.
- **Obligatorio**: nunca uses datos reales de pacientes, ni siquiera en local. Datos de prueba inventados.
- **Obligatorio**: los logs no contienen datos personales ni clínicos (nombres, teléfonos, diagnósticos, notas). Usa identificadores.
  - Una excepción nunca se pasa al log tal cual: se registra `Logging.redacted(e)` (raíz de `shared`), que conserva las clases y las trazas pero no los mensajes. Ya lo hacen las peticiones (también las excepciones que escapan de un filtro, en `UncaughtExceptionFilter`), los métodos y listeners `@Async` y las tareas programadas. `LoggedExceptionsTests` falla si una llamada al log de `src/main` recibe una excepción, su mensaje o su `toString()`; las excepciones justificadas van en su lista `ALLOWED`, con el motivo.
  - Si se añaden trazas distribuidas (Micrometer Tracing), los spans registran el mensaje de las excepciones que reciben, como la de un 500 que Spring deja en la petición: antes hay que configurarlas para que no lo hagan.
  - Un `@TransactionalEventListener` síncrono que falla lo registra Spring entero (`TransactionSynchronizationUtils`): el primero que se añada debe capturar sus excepciones y registrarlas con `Logging.redacted`.
  - No actives los loggers que escriben SQL, sus parámetros o las filas leídas (`spring.jpa.show-sql`, `org.hibernate.SQL`, `org.hibernate.orm.jdbc.bind`…), ni bajes `org.hibernate.orm.jdbc.error` de `error`. `SqlLoggingConfigurationTests` lo verifica.
- Auditoría (ADR 0012): las entidades con datos sensibles llevan `@AuditedEntity`, los métodos de servicio que leen una ficha, `@AuditedRead`, y los que leen una lista de la clínica, `@AuditedListRead`, llamados fuera de cualquier transacción abierta. En los repositorios de entidades auditadas no se usan consultas `@Modifying` ni borrados en lote (`AuditedRepositoriesTests`).
- Errores hacia el cliente con `ProblemDetail`, sin trazas ni mensajes internos, y sin repetir el valor recibido: un parámetro que no se puede convertir se nombra, pero su valor no se devuelve (`messages.properties`).
- Los enumerados de entrada son listas cerradas: solo se acepta el nombre exacto, nunca su posición (`1` o `"1"`), por `spring.jackson.datatype.enum.fail-on-numbers-for-enums` (#167). Un enumerado nuevo en un DTO o parámetro de entrada se añade a `EnumValuesApiTests`.
- No añadas dependencias nuevas (Maven o npm) sin justificarlo en el PR. Revisa licencia, mantenimiento y vulnerabilidades.
- Ficheros subidos: tipo real comprobado (Apache Tika), límite de tamaño, antivirus y descarga solo con URL firmada.
- Referencia de riesgos: OWASP Top 10:2025 y OWASP ASVS (ver la guía del proyecto).

### Datos

- Identificadores UUID v7 generados en la aplicación. Excepción: `user_account.id` es el `sub` de Keycloak (ADR 0015).
- Fechas con `timestamptz` (`OffsetDateTime`/`Instant` en Java); zona por defecto de la clínica, `Europe/Madrid`. Dos excepciones:
  - Las horas de reloj que se repiten cada semana, como el horario de apertura (`clinic_hours_of_operation`), van en `time` (`LocalTime`), porque son la hora local de la clínica en su zona horaria y no un instante (V003).
  - La tabla de bloqueos de ShedLock (`scheduler.shedlock`) usa `timestamp` en UTC, porque ShedLock escribe la hora de la base de datos sin zona y con `timestamptz` dos réplicas en zonas distintas no coincidirían (V005, ADR 0013).
- Importes en `numeric(12,2)` (`BigDecimal`), nunca `double`.
- Columnas de auditoría `created_at`, `created_by`, `updated_at`, `updated_by`; bloqueo optimista con `@Version` en lo editable.
- Borrado lógico (`deleted_at`) en pacientes y datos clínicos. Nunca `DELETE` físico de datos clínicos.
- Lo clínico no se sobrescribe: el odontograma es un historial de `tooth_finding`; las notas cerradas se corrigen con adendas.
- Numeración dental **FDI (ISO 3950)**: permanentes 11–48, temporales 51–85. Superficies M, D, O/I, V, L/P.
- Nombres alineados con HL7 FHIR cuando exista un recurso equivalente (Patient, Appointment, CarePlan, Procedure…).
- **Migraciones Flyway**: `V{NNN}__descripcion.sql` en `backend/src/main/resources/db/migration`. **Nunca edites una migración ya fusionada en `main`**: crea otra.

### Backend

- Un paquete por módulo bajo `app.dentasoft` (`tenancy`, `platform`, `audit`, `identity`, `patients`, `documents`, `scheduling`, `notifications`, `treatments`, `clinical`, `quotes`, `signatures`, `shared`). Solo es público lo que está en la raíz del paquete; lo demás va en subpaquetes `internal`, `web`, `persistence`.
- Los módulos se comunican por **eventos** (`ApplicationEventPublisher` + `@ApplicationModuleListener`) o por la API pública del otro módulo, nunca por sus clases internas. `ModularityTests` lo verifica.
- DTO como `record`; conversión con MapStruct; controladores finos, lógica en servicios.
- API REST bajo `/api/v1/...`, documentada con springdoc (OpenAPI). Paginación con `page`, `size`, `sort`.
- Textos de cara al usuario en el backend (emails, PDF) desde ficheros de mensajes, nunca literales en el código.

### Frontend

- Componentes standalone, `ChangeDetectionStrategy.OnPush`, signals para el estado.
- Una carpeta por módulo funcional en `src/app/features/` con carga diferida.
- **Obligatorio**: ningún texto visible escrito a mano en plantillas o componentes: todo con Transloco (`src/assets/i18n/es.json`), aunque de momento solo haya español.
- Un formulario se rellena con los datos del servidor con `loadForm` (`src/app/shared/forms`), que muestra al momento los errores de los datos que ya no son válidos, nunca con `form.reset(valores)`. `design-rules.test.mjs` lo verifica.
- Los campos de fecha usan el datepicker de Angular Material, que lee y muestra `dd/mm/aaaa` sea cual sea el idioma del navegador (`src/app/shared/forms/dates.ts`, #234), nunca `<input type="date">`. Un día sin hora pasa a `aaaa-mm-dd` con `toIsoDate` y vuelve con `fromIsoDate`, que usan el año, el mes y el día locales: nunca `toISOString()` ni `new Date('aaaa-mm-dd')`, que trabajan en UTC y mueven el día. `design-rules.test.mjs` lo verifica.
- Todo componente con calendario (`MatDatepickerModule`) lleva `providers: [provideDates()]`, nunca `app.config.ts` ni la ruta: allí los textos salen en inglés, y los diálogos fallan al abrirse (#231). `design-rules.test.mjs` lo verifica.
- El cliente de la API se genera con `pnpm api:gen`; no escribas a mano DTO que ya existen en el backend.
- Componentes de UI de Angular Material y CDK (ADR 0008); no mezcles otras librerías de componentes.
- La seguridad real está en el backend: ocultar un botón no es control de acceso.
- **Obligatorio en tareas de frontend**: toda pantalla usa los componentes de `src/app/shared/layout` y es de uno de los seis tipos de página de la sección «Maquetación» de `DESIGN.md` (inicio, listado, ficha, formulario, ajustes o ayuda). Las pantallas no definen anchos, cabeceras, barras de acciones ni avisos propios. `frontend/scripts/design-rules.test.mjs` falla si un fichero de `features/` usa `max-width`, `max-inline-size` (salvo `100%`, que solo impide salirse del contenedor) o un ancho fijo. La regla no tiene excepciones: no hay lista que excuse un ancho, y un test comprueba que no vuelva.
- **Obligatorio en tareas de frontend**: sigue el sistema de diseño de `DESIGN.md` (raíz del repositorio): tokens de color, tipografía, espaciado y forma, y sus reglas de componentes. Estilo enterprise y sobrio: esquinas de 4 px (6 px en paneles y diálogos), nunca botones en forma de píldora u óvalo, sin animaciones ni ripple. No escribas colores, tamaños ni radios a mano: usa las variables `--mat-sys-*` y `--ds-*`. Si cambias un token, actualiza `DESIGN.md` y `frontend/src/styles/_tokens.scss` en el mismo PR. No se aplica a tareas solo de backend.
- En tareas de frontend, consulta Modern Web Guidance antes de escribir código de interfaz, maquetación, rendimiento o API del navegador. Es una skill instalada a nivel global, no en el repositorio: no la añadas al proyecto.
- Las reglas del proyecto tienen prioridad sobre la guía: componentes de Angular Material y CDK (ADR 0008), textos con Transloco, signals y `OnPush`, CSP estricta y la seguridad en el backend. Si la guía propone algo que choca con ellas, se sigue la regla del proyecto y se explica en el PR.
- Compatibilidad de navegadores: Baseline «Widely available» en la fecha que fija la versión de Angular del proyecto (con Angular 22, el 7 de mayo de 2026, en `@angular/build`), sin `browserslist` propio.
  - Es lo que el build ya tiene como objetivo, y cubre Chrome y Edge de escritorio, Firefox y Safari en Mac e iPad, incluidos los equipos de una clínica que no se actualizan cada mes.
  - Lo que sea Baseline «Newly available» o aún no sea Baseline solo se usa como mejora progresiva: la pantalla funciona igual sin ello.
  - La firma en tablet es la app de Expo (`mobile/`), no el navegador, así que esto no se aplica allí.

### Tests

- Cada tarea entrega sus tests. Unitarios para la lógica, integración con Testcontainers para repositorios, seguridad y RLS.
- Un bug corregido lleva un test que lo reproduce.

### Guía de uso

- **Obligatorio**: una tarea que cambia lo que el usuario ve o hace crea o actualiza su página de `docs/guia/` en el mismo PR, con las normas de [`docs/guia/README.md`](docs/guia/README.md). Vale también para los bugs que cambian un paso, un texto o un permiso.
- Si la página está pendiente en el índice de la guía, la tarea escribe al menos la parte que toca. No deja el resto como hecho.
- Si la tarea no afecta al usuario (backend sin pantalla, infraestructura, tests), el PR dice «No afecta a la guía» y por qué.
- Los textos, botones y permisos de la página se comprueban contra `es.json` y el código, nunca de memoria.
- Las comillas « » de una página son solo para textos de la pantalla, y toda pantalla está en la columna «Pantallas» del índice. `frontend/scripts/guide` lo verifica.
- Si la tarea cambia una pantalla con captura en la guía, la captura se rehace en el mismo PR (`stack.sh guia`, ADR 0045).
- Al terminar un módulo, sus páginas se siguen paso a paso en el entorno de pruebas, se corrige lo que no coincida y se rehacen todas sus capturas.

## Flujo de trabajo con GitHub Issues

Cada tarea del plan tiene un issue en GitHub (título `Mxx-Tyy · …`, etiqueta `modulo:Mxx`, milestone del módulo) y aparece en el Project **Dentasoft MVP**. **Obligatorio**: todo trabajo parte de un issue y termina cerrándolo con un pull request. Se usa GitHub CLI (`gh`). En Claude Code, este flujo está automatizado con las skills `/tarea` y `/terminar-tarea` (`.claude/skills/`).

1. **Elegir la tarea**: la siguiente abierta del módulo en curso cuyas dependencias estén cerradas.
   ```powershell
   gh issue list --label modulo:M04 --state open
   gh issue view 12
   ```
   Si no hay issue para lo que se va a hacer, se crea antes (y se añade la tarea al fichero del módulo en `docs/plan/`).
2. **Tomarla**: `gh issue edit 12 --add-assignee "@me"`.
3. **Rama** con el número del issue y el ID de la tarea: `feature/12-M04-T02-busqueda-pacientes` (o `fix/…`, `chore/…`).
4. **Pull request en borrador al empezar**, con `Closes #12` en la descripción. Así el Project mueve la tarjeta a «En curso» automáticamente.
   ```powershell
   gh pr create --draft --title "feat(patients): búsqueda de pacientes [M04-T02]" --body "Closes #12"
   ```
5. **Commits** con Conventional Commits y el ID de la tarea: `feat(patients): búsqueda por nombre y teléfono [M04-T02]`.
   - **Pequeños desde el principio**: cada commit por debajo de unas 1000 líneas cambiadas (sin contar el código generado), separando la migración, las entidades, el servicio, la API y los tests cuando la tarea es grande. La revisión automática no admite commits más grandes, y partirlos después obliga a reescribir el historial ya publicado.
6. **Decisiones, bloqueos o cambios de alcance**: se dejan como comentario en el issue (`gh issue comment 12 --body "…"`), no solo en el chat.
7. **Trabajo nuevo descubierto** (un bug, algo que falta): issue nuevo con `gh issue create`, etiqueta del módulo y referencia al issue original. No se mezcla en el PR actual.
8. **Terminar**: marcar el PR como listo (`gh pr ready`), CI en verde y, en el mismo PR, cambiar el **Estado** de la tarea a `hecho` en `docs/plan/`. Al fusionar, el issue se cierra solo y la tarjeta pasa a «Hecho». Si hubo una decisión de arquitectura, añadir un ADR.

**Revisiones de código**: se repite la revisión mientras una ronda encuentre hallazgos de gravedad media o alta, o cuando las correcciones toquen seguridad, permisos, datos de pacientes, migraciones o multi-clínica. Se para cuando una ronda solo devuelve hallazgos bajos o informativos: se arreglan si llevan menos de 15 minutos o se anotan en el PR o como tarea del plan. Máximo 3 rondas; si a la tercera sigue habiendo hallazgos importantes, se para y se consulta a Cristhian.

Las revisiones de código excluyen los ficheros generados (pnpm-lock.yaml, código en src/app/api/); los lockfiles se verifican con --frozen-lockfile, audit y revisión de licencias.

## Protección del equipo

Los agentes trabajan aquí sin pedir permisos, en el equipo de una persona. Un error suyo no puede romperlo ni saltarse una revisión.

- **Obligatorio**: los contenedores usan su propio `node_modules`. Nunca se instala desde un contenedor ni desde WSL sobre el de Windows, ni se monta el repositorio con escritura: solo lectura (`:ro`), `docker build` o `bash infra/e2e/stack.sh`.
- **Obligatorio**: si algo daña el equipo (una instalación rota, ficheros borrados, una configuración cambiada), **para y avisa antes de intentar arreglarlo**. Di qué has ejecutado y qué ha cambiado.
- **Obligatorio**: si un comando se bloquea, haz lo que dice el mensaje. No busques otra forma de ejecutarlo, aunque Cristhian lo autorice en el chat: lo ejecuta él en su terminal.

En Claude Code lo aplican un hook (`.claude/hooks/guard.mjs`) y las reglas de `.claude/settings.json`, también con `bypassPermissions`, en Bash y en PowerShell:

| Bloqueado | En su lugar |
| --- | --- |
| Montar el repositorio con escritura en un contenedor | `:ro`, `docker build` o `stack.sh` |
| Instalar paquetes desde WSL, o copiar el `node_modules` de un contenedor | `pnpm install` en Windows |
| Borrar volúmenes de Docker y `prune`, salvo los de `dentasoft-e2e`; `docker compose config` sin `--quiet` | `bash infra/e2e/stack.sh down` |
| `git reset --hard`, `git clean`, push forzado, push a `main` | `git stash`, commits nuevos, un pull request |
| Fusionar un pull request, cerrar un issue | `gh pr ready` y `Closes #N` |
| Borrar en recursivo, salvo carpetas generadas (nunca `node_modules`) y dentro de `%TEMP%\claude` | `mktemp -d -p "$TEMP/claude"` para lo temporal |
| Leer `.ssh` o los `.env` | `infra/.env.example` |
| Ejecutar un script que no está en Git y hace algo de lo anterior | Revisarlo y añadirlo a Git |

- El hook y `.claude/settings.json` no se cambian de paso en otra tarea: van en un pull request dedicado. Edit y Write piden confirmación a Cristhian, y desde la terminal están bloqueados.
- Cada bloqueo tiene su test, y también los comandos normales que deben seguir funcionando: `node --test ".claude/hooks/*.test.mjs"`.
- **Límite**: evita errores, no es un aislamiento. Lee el comando, no lo que hace por dentro un programa. Lo que no entiende, lo bloquea. Un script añadido a Git cuenta como revisado: quien lo añade lo lee antes, y Cristhian lo ve en el pull request.

**Si el hook se rompe**, bloquea todas las herramientas que vigila. Cristhian lo desactiva en su terminal, en la carpeta del repositorio, y lo activa otra vez cuando está arreglado:

```powershell
Remove-Item .claude\settings.json          # desactiva el hook y las reglas
git restore .claude/settings.json          # los vuelve a activar
```

## Definición de terminado

Una tarea está terminada cuando:

- Cumple todos sus criterios de aceptación.
- Tiene tests y la CI está en verde (`mvnw verify`, `pnpm lint`, `pnpm test`, `pnpm build`).
- Respeta las reglas obligatorias de este fichero (multi-clínica, seguridad, i18n).
- La migración, si la hay, es nueva y reversible a mano o documentada.
- La documentación afectada (plan, ADR, README) está actualizada.
- La guía de uso (`docs/guia/`) explica lo que cambia para el usuario, o el PR dice por qué no le afecta.
