# M00 · Fundamentos técnicos

**Objetivo**: dejar el monorepo con backend, frontend e infraestructura local funcionando, calidad y CI desde el primer commit, para que los módulos funcionales solo añadan negocio.
**Depende de**: —
**Resultado**: `docker compose up` levanta los servicios, el backend arranca y responde `/actuator/health`, el frontend compila y la CI está en verde.

## Alcance

- Repositorio base, reglas para agentes, plan y plantillas de GitHub.
- Esqueleto de backend (Spring Boot 4, Spring Modulith) y de frontend (Angular 22, Angular Material, Transloco).
- Docker Compose local: PostgreSQL con pgvector, Keycloak, Redis, almacenamiento S3 (SeaweedFS), Mailpit y ClamAV.
- Calidad (formato, cobertura, tests) y CI en GitHub Actions.
- Base de seguridad transversal: cabeceras, CORS, errores, logs y límite de peticiones.

## Fuera de alcance

- Lógica de negocio, Keycloak configurado a fondo (M02) y despliegue a pruebas (M03).

## Tareas

### M00-T01 · Base del repositorio y documentación

- **Estado**: hecho
- **Depende de**: —
- **Descripción**: estructura de carpetas, ficheros base (`.gitattributes`, `.gitignore`, `.editorconfig`, `LICENSE`, `README`), `AGENTS.md`, `CLAUDE.md`, ADR iniciales, plan por módulos, plantillas de issue y PR, y script de sincronización con GitHub Issues.
- **Criterios de aceptación**:
  - [x] Carpetas `backend/`, `frontend/`, `mobile/`, `infra/`, `docs/`, `scripts/`, `.github/`
  - [x] `AGENTS.md` con reglas obligatorias y definición de terminado
  - [x] ADR 0001–0005 y plan M00–M13 con tareas
  - [x] Plantillas de issue y pull request
  - [x] Primer commit en `main` subido a GitHub
  - [x] Issues creados con `scripts/sync-issues.ps1` y un Project de GitHub con el tablero

### M00-T02 · Esqueleto del backend

- **Estado**: hecho
- **Depende de**: M00-T01
- **Descripción**: generar el proyecto Spring Boot 4 con Java 25 (dependencias de la guía), paquete raíz `app.dentasoft` (hasta M00-T15, `es.crisbr.dentasoft`), Spring Modulith con `ModularityTests`, Actuator, configuración por variables de entorno con valores locales por defecto, hilos virtuales y apagado ordenado.
- **Criterios de aceptación**:
  - [x] `.\mvnw.cmd verify` en verde
  - [x] `ModularityTests` verifica los módulos y genera su documentación
  - [x] `application.yml` sin secretos; perfil `local`
  - [x] Manejador global de errores con `ProblemDetail`
  - [x] springdoc expone `/v3/api-docs` y Swagger UI solo en perfiles no productivos
  - [x] Ningún dominio ni URL pública en el código ni en `application*.yml` fuera del perfil `local`; un test falla si encuentra `crisbr.es` o una URL `https://` fija en `backend/src/main`
  - [x] `dentasoft.urls` (`app`, `api`, `auth`) como record validado; valores por defecto solo en `local` y obligatorias por variables de entorno en el resto: sin ellas la app no arranca y el error dice cuál falta
  - [x] `dentasoft.cors.allowed-origins` preparada para M00-T08, por defecto `dentasoft.urls.app`; la URL del servidor en OpenAPI sale de `dentasoft.urls.api`
- **URLs públicas** (requisito añadido el 2026-11-23: el dominio actual, `crisbr.es`, es temporal y cambiará; el definitivo será `dentasoft.app`):

  | Variable | Propiedad | Valor en `local` |
  | --- | --- | --- |
  | `DENTASOFT_URLS_APP` | `dentasoft.urls.app` (frontend) | `http://localhost:4200` |
  | `DENTASOFT_URLS_API` | `dentasoft.urls.api` (backend) | `http://localhost:8080` |
  | `DENTASOFT_URLS_AUTH` | `dentasoft.urls.auth` (Keycloak) | `http://localhost:8180` |
  | `DENTASOFT_CORS_ALLOWED_ORIGINS` | `dentasoft.cors.allowed-origins` (lista separada por comas) | `dentasoft.urls.app` |

- **Reparto de dependencias del backend**: cada dependencia entra con la tarea que la usa por primera vez.

  | Tarea | Dependencias |
  | --- | --- |
  | M00-T02 | Web, Actuator, Validation, Spring Modulith, springdoc-openapi y Configuration Processor |
  | M00-T06 | Testcontainers (PostgreSQL), Spotless y JaCoCo |
  | M00-T08 | Spring Data Redis, Bucket4j y Testcontainers (Redis, adelantado de M00-T06 para probar el límite de peticiones) |
  | M01-T01 | Spring Data JPA, PostgreSQL y Flyway (con `flyway-database-postgresql`) |
  | M02-T02 | Spring Security y OAuth2 Resource Server |
  | M05 | AWS SDK v2 S3, Apache Tika, OpenHTMLtoPDF y Thymeleaf |
  | M07-T02 | Spring Mail |

  No se usa `spring-boot-docker-compose`: los servicios se levantan a mano desde `infra/`.

### M00-T03 · Infraestructura local con Docker Compose

- **Estado**: hecho
- **Depende de**: M00-T01
- **Descripción**: `infra/compose.yml` y `infra/compose.local.yml` con PostgreSQL (`pgvector/pgvector`), roles `dentasoft_owner` y `dentasoft_app`, Keycloak, Redis, almacenamiento S3 con bucket `dentasoft-docs` versionado, Mailpit y ClamAV (perfil opcional `antivirus`). Versiones fijadas en `.env.example`. El S3 local es SeaweedFS en lugar de MinIO, que dejó de publicar imágenes (ADR 0007).
- **Criterios de aceptación**:
  - [x] `docker compose -f compose.yml -f compose.local.yml up -d --wait` deja todos los servicios sanos
  - [x] Script de init crea bases, roles y la extensión `vector`
  - [x] `.env.example` sin valores reales y `.env` ignorado por Git
  - [x] Límites de memoria por servicio
  - [x] Tabla de URLs locales en `infra/README.md`

### M00-T04 · Imagen Docker del backend

- **Estado**: hecho
- **Depende de**: M00-T02
- **Descripción**: `backend/Dockerfile` multi-etapa con capas de Spring Boot, JRE 25, usuario sin privilegios y health check; servicio `app` opcional en Compose (perfil `app`) para probar la app en contenedor.
- **Criterios de aceptación**:
  - [x] La imagen arranca contra la infraestructura local y responde `/actuator/health/readiness`
  - [x] El proceso corre con UID distinto de 0
  - [x] Trivy no reporta vulnerabilidades críticas

### M00-T05 · Esqueleto del frontend

- **Estado**: hecho
- **Depende de**: M00-T01
- **Descripción**: Angular 22 sin SSR con pnpm, Angular Material y CDK (tema y tokens de diseño, ADR 0008), Transloco con `es.json`, ESLint y Prettier, estructura `core/shared/api/features`, layout base (barra lateral, cabecera, área de contenido) y página de inicio que llama a `/actuator/health`. Las URL de la API y de Keycloak no van escritas en el código: se generan en el build desde variables de entorno (`DENTASOFT_URLS_API`, `DENTASOFT_URLS_AUTH`), con `localhost` solo para desarrollo (ADR 0006).
- **Criterios de aceptación**:
  - [x] `pnpm lint`, `pnpm test --watch=false` y `pnpm build` en verde
  - [x] Ningún texto visible sin Transloco
  - [x] `.nvmrc` con la versión de Node
  - [x] `vercel.json` con reescrituras de SPA y cabeceras de seguridad
  - [x] Ningún dominio escrito en `src/`; un build con otras variables apunta a otro dominio sin tocar código

### M00-T06 · Calidad y tests base

- **Estado**: hecho
- **Depende de**: M00-T02
- **Descripción**: Spotless (formato), JaCoCo (cobertura), clase base de integración con Testcontainers (PostgreSQL, Redis; el contenedor de Redis ya existe desde M00-T08 en `TestRedisConfiguration`) y datos de prueba inventados; scripts `api:gen` (ng-openapi-gen) y formato en el frontend. La base es la anotación `@IntegrationTest`. Su PostgreSQL usa la imagen y el script de init de `infra/`, y el driver queda en scope test hasta que M01-T01 añada JDBC, Flyway y `@ServiceConnection`. El cliente generado (`src/app/api`) va en el repositorio sin ninguna URL escrita: la URL base sale de `config.json`.
- **Criterios de aceptación**:
  - [x] `mvnw verify` falla si el formato no es correcto
  - [x] Test de integración de ejemplo usando Testcontainers
  - [x] `pnpm api:gen` genera el cliente desde el backend local

### M00-T07 · Integración continua

- **Estado**: hecho
- **Depende de**: M00-T04, M00-T05
- **Descripción**: workflow `ci.yml` con filtro por rutas (backend, frontend), build de imagen en `main`, escaneo de secretos (gitleaks), CodeQL, Dependabot y Trivy; protección de la rama `main`.
- **Criterios de aceptación**:
  - [x] Un PR que solo toca el frontend no compila el backend, y no queda bloqueado por checks obligatorios
  - [x] La imagen se publica en GHCR con la etiqueta del commit al fusionar en `main`
  - [x] `main` exige PR y CI en verde
  - [x] *Actions* fijadas por hash

### M00-T08 · Base de seguridad transversal

- **Estado**: hecho
- **Depende de**: M00-T02
- **Descripción**: cabeceras de seguridad, CORS por variable de entorno, logs en JSON sin datos personales (con ID de petición), límite de peticiones por IP y por usuario con Bucket4j sobre Redis, y tamaño máximo de petición.
- **Criterios de aceptación**:
  - [x] Tests de las cabeceras y de CORS
  - [x] Superar el límite devuelve 429 con `ProblemDetail`
  - [x] Cada línea de log lleva el ID de petición y ningún dato personal

### M00-T09 · Ajustes de la revisión de M00-T02

- **Estado**: hecho
- **Depende de**: M00-T02
- **Descripción**: hallazgos informativos de la revisión de Gentle AI del PR #87 (M00-T02). Refuerzo de la comprobación de dominios fijos, tests que faltan en el manejador de errores y en la configuración, y un comentario que exagera lo que garantiza. El log de los errores 500 con la excepción completa queda fuera: es de M00-T08.
- **Criterios de aceptación**:
  - [x] `NoHardcodedUrlsTests` también falla con una URL `http://` fija en `backend/src/main`, salvo `localhost` en `application-local.yml`
  - [x] Test de `ConstraintViolationException` con violaciones reales: `errors` lleva el nombre del campo (último nodo de la ruta) y nunca el valor rechazado
  - [x] El test de URL no válida comprueba que falla `dentasoft.urls.app` por la restricción de URL, no cualquier error de `dentasoft.urls`
  - [x] Test de un origen CORS no válido en `DENTASOFT_CORS_ALLOWED_ORIGINS`: la app no arranca
  - [x] El comentario de `application-prod.yml` no promete que otro perfil no pueda cambiar esos valores

### M00-T10 · Script para arrancar el backend en local

- **Estado**: hecho
- **Depende de**: M00-T03
- **Descripción**: `mvnw spring-boot:run` no arranca sin las contraseñas y el secreto de Keycloak de `infra/.env`, y algunas variables tienen en el backend otro nombre que en `.env`. Un script `scripts/run-backend.ps1` carga `infra/.env` solo en su proceso, traduce los nombres a los que espera el backend y lanza `mvnw spring-boot:run`.
- **Criterios de aceptación**:
  - [x] `scripts/run-backend.ps1` lee `infra/.env` y fija las variables solo en el entorno de su proceso: no las escribe en ningún fichero ni en el entorno del usuario o de la máquina, y no las muestra en pantalla ni en el log
  - [x] Traduce las variables de `infra/.env` a los nombres que espera el backend, con la misma correspondencia que el servicio `app` de `infra/compose.local.yml` (por ejemplo, `DENTASOFT_KC_BACKEND_CLIENT_SECRET` → `DENTASOFT_KEYCLOAK_ADMIN_CLIENT_SECRET`)
  - [x] Lanza `backend\mvnw.cmd spring-boot:run` con el perfil local y devuelve su código de salida
  - [x] Si falta `infra/.env` o una variable obligatoria, falla con un mensaje que dice cuál falta, sin mostrar ningún valor
  - [x] Documentado en `backend/README.md`

### M00-T11 · Tests de los scripts en la CI

- **Estado**: hecho
- **Depende de**: M00-T07, M00-T10
- **Descripción**: los tests de Pester de `scripts/` (de momento, `run-backend.Tests.ps1`) solo se ejecutan a mano. La CI debe ejecutarlos cuando cambie algún fichero de `scripts/`, como ya hace con `backend/` y `frontend/`.
- **Criterios de aceptación**:
  - [x] `.github/workflows/ci.yml` tiene un filtro `scripts` en el job `changes` (`scripts/**` y el propio `ci.yml`) y un job que ejecuta los tests de Pester de `scripts/` solo cuando ese filtro cambia
  - [x] El job corre en Windows con Windows PowerShell 5.1, como en local, y falla si falla algún test
  - [x] Los tests se ejecutan con una versión de Pester fija y compatible con la sintaxis de los tests (hoy, la 3.4 que trae Windows); si se cambia de versión, se adapta la sintaxis y se documenta cómo instalarla en local
  - [x] `ci-ok` tiene en cuenta el job nuevo: falla si falla, y no si se ha saltado porque no cambió `scripts/`
  - [x] Los tests no leen `infra/.env` ni necesitan secretos
  - [x] Documentado en `backend/README.md` (apartado del script) o en el README de la CI que corresponda

### M00-T12 · Caché de la imagen del backend en la CI

- **Estado**: hecho
- **Depende de**: M00-T04, M00-T07
- **Descripción**: el job `image` falla de forma intermitente porque Maven Central responde HTTP 429: cada build de `backend/Dockerfile` descarga otra vez la distribución de Maven y todas las dependencias, ya que la caché `--mount=type=cache` no se conserva entre ejecuciones de GitHub Actions (issue #144). El Dockerfile separa las dependencias en una capa propia y la CI guarda las capas entre ejecuciones con la caché de GitHub Actions de BuildKit (`cache-from`/`cache-to` con `type=gha`).
- **Criterios de aceptación**:
  - [x] `backend/Dockerfile` descarga Maven y las dependencias en una capa que solo depende del Maven Wrapper y de `pom.xml`, antes de copiar `src/`, y compila sin acceso a la red, así que un cambio de código no vuelve a descargar nada
  - [x] El job `image` construye con Buildx y guarda las capas de todas las etapas en la caché de GitHub Actions; un PR reutiliza la caché de `main`
  - [x] Con la caché disponible y sin cambios en `pom.xml`, el job `image` no descarga nada de Maven Central
  - [x] La imagen resultante es la misma que antes: etiquetas, escaneo con Trivy y publicación en GHCR sin cambios, y `docker build -t dentasoft-backend:local backend` sigue funcionando en local
  - [x] Documentado en `docs/operaciones/integracion-continua.md`

### M00-T13 · Guía Modern Web Guidance en las reglas del frontend

- **Estado**: hecho
- **Depende de**: M00-T01
- **Descripción**: añadir a la sección Frontend de `AGENTS.md` cuándo consultar la skill Modern Web Guidance (instalada a nivel global, no en el proyecto), la prioridad de las reglas del proyecto sobre la guía y el objetivo de compatibilidad de navegadores.
- **Criterios de aceptación**:
  - [x] `AGENTS.md` indica consultar Modern Web Guidance antes de escribir código de interfaz, maquetación, rendimiento o API del navegador
  - [x] Las reglas del proyecto tienen prioridad (Angular Material y CDK, Transloco, signals y OnPush, CSP estricta, seguridad en el backend); un choque se resuelve con la regla del proyecto y se explica en el PR
  - [x] Objetivo de compatibilidad definido y justificado por los navegadores de las clínicas: Baseline «Widely available» en la fecha de la versión de Angular del proyecto
  - [x] La skill no se instala en el proyecto

### M00-T14 · Sistema de diseño (DESIGN.md) aplicado al tema y a las pantallas

- **Estado**: hecho
- **Depende de**: M00-T05
- **Descripción**: adoptar el sistema de diseño de `DESIGN.md` (raíz del repositorio) y la regla que lo hace obligatorio en la sección Frontend de `AGENTS.md`, y aplicarlo al tema de Angular Material y a las pantallas existentes. Estilo enterprise y sobrio: esquinas de 4 px (6 px en paneles y diálogos), sin píldoras, sin ripple ni animaciones de movimiento, densidad -1 (issue #169).
- **Criterios de aceptación**:
  - [x] `DESIGN.md` y la regla de `AGENTS.md` en el repositorio; `npx @google/design.md lint DESIGN.md` sin errores y sin añadirlo como dependencia
  - [x] Esquinas del tema y de los botones a 4 px (`mat.button-overrides` con todos los `*-container-shape`, también chips, botones de icono y menús); paneles y diálogos a 6 px
  - [x] Ripple desactivado globalmente y animaciones de Material desactivadas si la versión lo permite
  - [x] Densidad del tema a -1
  - [x] Colores y radios de `frontend/src/styles/_tokens.scss` alineados con los tokens de `DESIGN.md` (sin `--ds-radius-md` de 8 px)
  - [x] Color terciario índigo cambiado por uno coherente con el sistema
  - [x] Las pantallas existentes usan las variables en lugar de colores, tamaños o radios escritos a mano
  - [x] Un script con test, como `no-hardcoded-urls`, falla si un `.scss` del proyecto tiene un `border-radius` mayor de 6 px, en forma de píldora (`999px`, `50vh`…) o `50%` fuera de avatares y puntos, o una `transition`/`animation` de movimiento
  - [x] Pantallas existentes revisadas a mano en Chrome, con capturas en el PR

### M00-T15 · Paquete raíz app.dentasoft

- **Estado**: hecho
- **Depende de**: M00-T02
- **Descripción**: renombrar el paquete raíz `es.crisbr.dentasoft` a `app.dentasoft`, porque el dominio definitivo será `dentasoft.app`. En su propio PR y sin ningún otro cambio: paquetes Java, `groupId` de Maven, Spring Modulith, ArchUnit, configuración de logs, `AGENTS.md`, `CLAUDE.md`, skills y documentación. El dominio sigue saliendo solo de variables (ADR 0006): `dentasoft.app` no se escribe en el código.
- **Criterios de aceptación**:
  - [x] Ningún resto de `es.crisbr` ni de `es/crisbr` (recursos, `META-INF/spring/*.imports`, `META-INF/services`, ubicaciones de Flyway o ArchUnit como texto), salvo el historial de `.gitleaksignore` y el nombre antiguo citado en las descripciones de M00-T02 y de esta tarea
  - [x] La clase principal de Spring Boot está en `app.dentasoft`
  - [x] La base de datos no guarda nombres completos de clases (eventos de Spring Modulith, columnas `jsonb` u otras tablas); si los guardara, se migran en una migración nueva, sin editar ninguna fusionada
  - [x] Redis: ninguna caché ni sesión guarda nombres de clase (`@class` de Jackson); si alguna lo hace, se documenta cómo se invalidan sus claves al desplegar o la lectura tolera el fallo
  - [x] Las claves de `messages.properties` de las validaciones propias siguen resolviéndose con el paquete nuevo
  - [x] Las referencias a `crisbr.es` como dominio temporal de la documentación indican que el definitivo será `dentasoft.app`
  - [x] `pnpm api:gen` no cambia el cliente generado
  - [x] `mvnw verify` en verde, incluidos `NoHardcodedUrlsTests`, `ModularityTests` y los de aislamiento, y el arranque local con `infra/e2e/stack.sh` pasa con el commit final
  - [x] El resultado de cada comprobación queda en la descripción del PR

### M00-T16 · Sistema de maquetación de pantallas

- **Estado**: hecho
- **Depende de**: M00-T14
- **Descripción**: un sistema de maquetación común antes de cualquier pantalla nueva: sección obligatoria «Maquetación» en `DESIGN.md`, componentes compartidos en `shared/layout`, el marco de la aplicación (barra superior, menú lateral con grupos) y los controles que impiden volver a maquetar cada pantalla a mano. Solo distribución y estructura: los colores y estilos de `DESIGN.md` no cambian. Las pantallas existentes se rehacen después, en una tarea por zona (M00-T17 a M00-T20).
- **Criterios de aceptación**:
  - [x] `DESIGN.md` tiene la sección obligatoria «Maquetación»: marco (barra superior de 48 px con marca, selector de clínica, buscador global con Ctrl+K y menú de usuario; menú lateral con grupos «Clínica», «Gestión», «Administración» que se pliega a barra de iconos), solo tres anchos de contenido (completo, amplio de 1280 px y formulario de 960 px, centrados), cuatro tipos de página (listado, ficha, formulario y ajustes), espaciado solo con los tokens existentes, rejilla de 12 a 6 y a 1 columna en pantallas estrechas y accesibilidad (un h1 por página, encabezados en orden, regiones con nombre, teclado y foco visible)
  - [x] `AGENTS.md`: regla obligatoria de que toda pantalla usa estos componentes y uno de los cuatro tipos de página, sin anchos, cabeceras, barras de acciones ni avisos propios
  - [x] Componentes en `shared/layout` (standalone, OnPush, signals, Transloco, con tests): `app-page` (variante de ancho), `app-page-header`, `app-list-toolbar`, `app-form-grid` con `[span]="s|m|l|full"`, `app-form-section`, `app-action-bar`, `app-detail-grid`, `app-split-layout`, `app-empty-state` y `app-alert`, que conserva `role="status"` para avisos y `role="alert"` para errores
  - [x] Marco: el botón de la clínica permite cambiar de clínica si el usuario tiene varias y lleva a `/clinica` si solo tiene una; menú de usuario con nombre, preferencias y salir
  - [x] Buscador global de pacientes: busca desde 3 caracteres y tras unos 300 ms sin escribir, cancela la petición anterior y el texto buscado nunca va en la URL de la pantalla; cada búsqueda queda en la auditoría
  - [x] `frontend/scripts/design-rules.test.mjs` falla si un fichero de `features/` usa `max-width`, `max-inline-size` o un ancho fijo, salvo una lista de excepciones que solo puede encoger: el test falla si se añade una entrada y si una entrada ya no hace falta
  - [x] Capturas automáticas con Playwright de cada pantalla a 1440×900 y 1366×768, solo desde la pila e2e con datos inventados, como artefacto de la CI con `retention-days: 7`
  - [x] Comprobaciones de accesibilidad con `@axe-core/playwright` (solo en tests), justificadas en el PR

### M00-T17 · Pantallas de pacientes con el sistema de maquetación

- **Estado**: hecho
- **Depende de**: M00-T16
- **Descripción**: rehacer el listado, la ficha y los formularios de pacientes con los componentes de `shared/layout` y los tipos de página de la sección «Maquetación» de `DESIGN.md`, sin cambiar el backend. El listado pasa a un solo cuadro de búsqueda.
- **Criterios de aceptación**:
  - [x] La regla de anchos acepta `max-width: 100%` y `max-inline-size: 100%` (no son anchos fijos) y la lista de excepciones pierde las 5 entradas de contenedores de tabla que ya no hacen falta
  - [x] Listado: un solo cuadro de búsqueda en lugar de los cuatro campos, sin tocar el backend. El frontend clasifica lo escrito y lo envía al parámetro existente: DNI/NIE válido → DNI; teléfono español (9 dígitos, con o sin +34) → teléfono; otro número → n.º de historia; el resto → nombre. El estado queda como filtro compacto en la misma barra. Tests unitarios de la clasificación, incluidos los casos ambiguos
  - [x] La fila pulsable es un enlace real (`<a routerLink>` en el nombre, extendido a toda la fila), para que Ctrl+clic abra la ficha en otra pestaña
  - [x] Al volver de la ficha, el listado conserva búsqueda, estado y página, sin poner el texto buscado en la URL
  - [x] Formularios de paciente y antecedentes con `app-page width="form"`, `app-form-grid`, `app-form-section` y `app-action-bar`
  - [x] Ficha con migas de pan, cabecera con datos clave, estado y acciones, y la alerta de alergias en la franja de avisos
  - [x] Sin excepciones de anchos de pacientes en `design-rules-widths.json`; la e2e y las comprobaciones de axe siguen en verde

### M00-T18 · Pantallas de configuración con el sistema de maquetación

- **Estado**: hecho
- **Depende de**: M00-T16
- **Descripción**: rehacer la configuración (Clínica, Privacidad y RGPD, Preferencias) con los componentes de `shared/layout` y el tipo de página «Ajustes» de `DESIGN.md`, sin cambiar el backend. `app-alert` recupera un icono por tipo de aviso.
- **Criterios de aceptación**:
  - [x] `app-alert` muestra un icono por tipo de aviso (información, aviso, error y éxito con `check-circle`), marcado como decorativo
  - [x] Componente compartido para el tipo de página «Ajustes» (subnavegación a la izquierda y contenido a la derecha), usado por la configuración con `app-page` y `app-page-header`
  - [x] Variante no fija de `app-action-bar` para los bloques de las páginas de ajustes, recogida en `DESIGN.md`. El Guardar de cada bloque está desactivado si el bloque no tiene cambios o no es válido
  - [x] Si hay cambios sin guardar en cualquier bloque, salir de la página o cambiar de sección pide confirmación (guard de salida), con su test
  - [x] Clínica, Privacidad y Preferencias con `app-form-section`, `app-form-grid`, `app-detail-grid` y `app-alert`, sin avisos, barras de acciones ni clases de ocultación propias
  - [x] Sin excepciones de anchos de la configuración en `design-rules-widths.json`; la e2e y las comprobaciones de axe siguen en verde

### M00-T19 · Usuarios, profesionales y auditoría con el sistema de maquetación

- **Estado**: hecho
- **Depende de**: M00-T18
- **Descripción**: rehacer las secciones Usuarios y roles, Profesionales y Seguridad y auditoría de la configuración con los componentes de `shared/layout` y el tipo de página «Ajustes» de `DESIGN.md`, sin cambiar el backend. Además, todo formulario que carga datos del servidor muestra al momento los errores de los datos que no son válidos, resuelto en un sitio común.
- **Criterios de aceptación**:
  - [x] Si al cargar un formulario algún dato del servidor no es válido, el error se muestra al momento (sin esperar a que se toque el campo), resuelto en un sitio común para todos los formularios (`loadForm` en `shared/forms`) y con su test. Un formulario nuevo y vacío no muestra errores hasta que se toca
  - [x] Tras cargar datos con un campo inválido, el formulario sigue sin cambios (`dirty = false`), para que el aviso de cambios sin guardar no salte si el usuario no ha tocado nada
  - [x] `design-rules.test.mjs` falla si un fichero de `features/` rellena un formulario con `reset(<valores>)` en lugar de `loadForm`
  - [x] Usuarios y roles, Profesionales y Seguridad y auditoría con `app-form-section`, `app-form-grid`, `app-action-bar`, `app-empty-state`, `app-alert` y `app-form-actions`, sin avisos, cargas, barras de acciones ni anchos propios
  - [x] Sin excepciones de anchos de M00-T19 en `design-rules-widths.json`; la e2e y las comprobaciones de axe siguen en verde

### M00-T20 · Inicio, selector de clínica y plataforma con el sistema de maquetación

- **Estado**: hecho
- **Depende de**: M00-T19
- **Descripción**: rehacer el Inicio, el selector de clínica y la sección Plataforma de la configuración con los componentes de `shared/layout` y los tipos de página de `DESIGN.md`, sin cambiar el backend. Con ellas desaparecen las últimas excepciones de anchos, y la regla de anchos pasa a ser absoluta.
- **Criterios de aceptación**:
  - [x] Inicio, selector de clínica y Plataforma con `app-page`, `app-page-header`, `app-form-section`, `app-form-grid`, `app-alert` y `app-empty-state`, sin anchos, avisos, cargas ni barras de acciones propios
  - [x] `validateOnSave` desaparece de `app-form-actions`: Guardar está desactivado mientras el formulario no es válido, también en la Plataforma, y el motivo se ve en pantalla
  - [x] `design-rules-widths.json` y el código de excepciones de `design-rules.test.mjs` desaparecen: la regla de anchos es absoluta, con un test que lo comprueba
  - [x] La e2e y las comprobaciones de axe siguen en verde

### M00-T21 · Base de la guía de uso

- **Estado**: hecho
- **Depende de**: M00-T20
- **Descripción**: lo que necesita la guía de `docs/guia/` para no quedarse vieja: capturas sacadas de los tests e2e y comprobaciones automáticas. Incluye una primera página real, «Dar una cita y buscar un hueco», para probar la plantilla antes de escribir las demás.
- **Criterios de aceptación**:
  - [x] Un comando saca de los e2e las capturas que usa la guía, con datos inventados, y las deja junto a las páginas. ADR con dónde se guardan y cómo se evita que cada PR cambie imágenes sin motivo
  - [x] Un test falla si una pantalla (las rutas y las secciones de Configuración) no está en el índice de la guía, si un enlace o una captura no existe, o si una página no dice quién puede hacerlo
  - [x] Un test falla si una página cita entre comillas un botón o un aviso que ya no está en `es.json`
  - [x] Los tests se ejecutan en la CI también cuando solo cambia `docs/guia/`
  - [x] Página «Dar una cita y buscar un hueco» escrita y enlazada en el índice

### M00-T25 · Ayuda dentro de la aplicación

- **Estado**: hecho
- **Depende de**: M00-T21
- **Descripción**: apartado «Ayuda» que muestra las páginas de `docs/guia/` dentro de Dentasoft, sin escribirlas dos veces, con el diseño aprobado de [`docs/guia/diseno.md`](../guia/diseno.md): portada, página y ayuda al lado de la pantalla. Va antes que las demás guías para que se escriban viéndolas con su aspecto final.
- **Criterios de aceptación**:
  - [x] Portada, página y panel como en `docs/guia/diseno.md`, con los componentes de `shared/layout`. `DESIGN.md` recoge el tipo de página «Ayuda» y su ancho de lectura
  - [x] El buscador encuentra por título, texto y palabras de `buscar`, sin tildes ni mayúsculas, y funciona sin enviar al servidor lo que se escribe
  - [x] El panel abre la guía de la pantalla actual sin perder lo que se estaba escribiendo
  - [x] Se usa entera con el teclado, sin hallazgos de axe, y se lee bien en una tablet
  - [x] Se carga aparte: el paquete inicial no pasa de su límite (ADR 0044)
  - [x] Los ficheros se convierten al compilar, sin HTML arbitrario y sin relajar la CSP
  - [x] Una página se puede imprimir
  - [x] Cristhian aprueba la página «Dar una cita y buscar un hueco» ya dentro de la aplicación, antes de escribir las demás

### M00-T22 · Guía: primeros pasos y configuración

- **Estado**: pendiente
- **Depende de**: M00-T25
- **Descripción**: páginas de los apartados «Primeros pasos» y «Configuración» del índice de `docs/guia/README.md`, y «Permisos de cada rol» de «Consulta rápida», sobre lo ya desarrollado en M01, M02, M04-T07 y M06-T07. «Poner en marcha la clínica» da el orden completo, desde la invitación hasta poder dar la primera cita.
- **Criterios de aceptación**:
  - [ ] Escritas y enlazadas todas sus páginas del índice
  - [ ] «Permisos de cada rol» coincide con lo que comprueba el backend, no solo con lo que muestra el menú
  - [ ] Los pasos de «Poner en marcha la clínica» se han seguido con una clínica nueva y vacía
  - [ ] Los fallos que aparezcan al escribirla tienen su issue

### M00-T23 · Guía: pacientes y documentos

- **Estado**: pendiente
- **Depende de**: M00-T25
- **Descripción**: páginas del apartado «Pacientes» del índice, sobre lo ya desarrollado en M04 y M05.
- **Criterios de aceptación**:
  - [ ] Escritas y enlazadas todas sus páginas del índice
  - [ ] Explican la diferencia entre «no consta» y «sin alergias conocidas», qué se anula al dar de baja y qué no se puede deshacer
  - [ ] Los fallos que aparezcan al escribirla tienen su issue

### M00-T24 · Guía: agenda

- **Estado**: pendiente
- **Depende de**: M00-T25
- **Descripción**: páginas del apartado «Agenda» del índice que no escribió M00-T21, y «Estados de una cita» y «Avisos y qué significan» de «Consulta rápida», sobre lo ya desarrollado en M06.
- **Criterios de aceptación**:
  - [ ] Escritas y enlazadas todas sus páginas del índice
  - [ ] Explican qué significa cada estado de una cita y a cuáles puede pasar
  - [ ] Los fallos que aparezcan al escribirla tienen su issue

### M00-T26 · Guía de la plataforma y mapa del sistema

- **Estado**: pendiente
- **Depende de**: M00-T25
- **Descripción**: para quien administra Dentasoft. Páginas del apartado «Plataforma» del índice y un documento que explique el sistema completo en una lectura corta: qué piezas hay, qué hace cada módulo, por dónde pasa una petición, dónde están los datos y qué documento leer para cada cosa.
- **Criterios de aceptación**:
  - [ ] Escritas y enlazadas las páginas de «Plataforma»
  - [ ] `docs/sistema.md` con un diagrama, el estado real de cada módulo y enlaces a los ADR y a `operaciones/`, sin repetirlos
  - [ ] `docs/README.md` y el `README.md` de la raíz enlazan a los dos y están al día

### M00-T27 · Protección del equipo de desarrollo

- **Estado**: hecho
- **Depende de**: —
- **Descripción**: el equipo de desarrollo, a salvo de un error de un agente que trabaja sin pedir permisos. Va antes del segundo PR de M00-T25. Dos partes: que `pnpm install` funcione en Windows (error 448, por la protección RedirectionGuard heredada por la terminal) y bloqueos que se ejecutan de verdad en Claude Code (hook `PreToolUse` y reglas `deny`), también con `bypassPermissions`.
- **Criterios de aceptación**:
  - [x] `pnpm install`, `pnpm build` y `pnpm test` funcionan en Windows. `frontend/README.md` dice cómo reconocer el error 448, la comprobación con un junction y la solución, y separa lo demostrado de lo probable
  - [x] Bloqueado en Bash y PowerShell: montar el repositorio con escritura en un contenedor (salvo `infra/e2e/stack.sh`), instalar paquetes desde un contenedor o WSL sobre el `node_modules` de Windows, borrar volúmenes de Docker (salvo `dentasoft-e2e`), `git reset --hard`, `git clean -fd`, push a `main`, push forzado, fusionar un PR, cerrar un issue, y leer `.ssh` o los `.env`
  - [x] Borrado recursivo: solo carpetas generadas (nunca `node_modules`) y dentro de `%TEMP%\claude`, comprobando la ruta real
  - [x] Un texto que menciona un comando no se bloquea, y los comandos normales siguen funcionando. Cada caso tiene su test, en la CI
  - [x] El hook se protege a sí mismo. Si falla, bloquea y dice el comando exacto para desactivarlo, que también está en `AGENTS.md`
  - [x] Probado con `bypassPermissions` en un clon desechable, con comandos inofensivos. Medido lo que tarda en cada comando
  - [x] `AGENTS.md`: los contenedores usan su propio `node_modules`, y si algo daña el equipo, se para y se avisa antes de intentar arreglarlo

### M00-T28 · El primer día en una clínica nueva

- **Estado**: hecho
- **Depende de**: M00-T25
- **Descripción**: los puntos en los que alguien que empieza se queda sin saber cómo seguir, encontrados al seguir «Poner en marcha la clínica» con una clínica nueva y vacía (#310). La guía los explica, pero la pantalla debería bastar. «Inicio» va aparte (#336) y el correo de la invitación, en #161.
- **Criterios de aceptación**:
  - [x] Después de aceptar la invitación hay un botón para seguir
  - [x] La agenda vacía enlaza a donde se crean los profesionales, para quien puede crearlos. A quien no puede, le dice a quién pedírselo
  - [x] Se sabe por qué no se puede usar un botón, también con teclado y con lector de pantalla, con una sola solución en `shared` que sirve para todos los formularios. Revisados todos los botones de la puesta en marcha. Las pantallas que quedan, en #342
  - [x] El horario de un profesional en un día cerrado lleva al horario de la clínica
  - [x] Al invitar a alguien de odontología o higiene dental, la pantalla avisa de que falta su ficha de profesional, con un enlace para crearla que solo ve quien puede
  - [x] En «Horario de apertura», el botón «Quitar» se ve junto al tramo que borra
  - [ ] Al terminar de crear la cuenta, la persona entra directamente, solo si Keycloak lo ofrece sin debilitar la seguridad. Si no, se le avisa de que se le pedirá un código nuevo (#161). **Decidido, no hecho aquí**: Keycloak 26.8 termina siempre el enlace de la invitación sin abrir la sesión, así que no hay entrada directa. El aviso se hace en #161
  - [x] Los enlaces entre pantallas avisan antes de perder algo a medio escribir
  - [x] Textos con Transloco. Comprobado con una clínica nueva y vacía, y las páginas de la guía y sus capturas al día

### M00-T29 · «Inicio»: puesta en marcha de la clínica

- **Estado**: hecho
- **Depende de**: M00-T28
- **Descripción**: «Inicio» deja de mostrar el estado del servidor, que a una clínica no le sirve. Mientras falte algo por configurar, Administración ve la lista «Pon en marcha tu clínica», calculada con los datos reales de la clínica activa. Los demás roles, y Administración al terminar, ven accesos directos a lo que su rol puede hacer. Sin estadísticas ni gráficos. Encontrado al seguir la guía con una clínica nueva (#310).
- **Criterios de aceptación**:
  - [x] Ningún rol de clínica ve el estado del servidor
  - [x] Cada punto de la lista (datos y horario de apertura, gabinetes, equipo, profesionales, horario semanal de los profesionales) se calcula con los datos reales de la clínica activa, no con una marca guardada a mano
  - [x] La lista desaparece al completarse. También se puede ocultar antes y volver a mostrar: vale para esa persona en esa clínica, en cualquier ordenador
  - [x] En una clínica que ya está en marcha, la lista no aparece ni un instante al entrar
  - [x] Cada rol solo ve accesos a pantallas que puede usar. La administración de la plataforma, sin clínica, va a «Plataforma»
  - [x] Al cambiar de clínica, «Inicio» muestra la de la nueva. Un test comprueba que no se mezclan
  - [x] «Inicio» no muestra datos de pacientes
  - [x] Un fallo al cargar un punto no bloquea los demás ni lo da por hecho
  - [x] Textos con Transloco, accesible con teclado, y capturas a 1440, 768 y 390 px
  - [x] Actualizados `DESIGN.md` y las páginas de la guía que hablan de «Inicio», con sus capturas

### M00-T30 · Las pantallas que quedan dicen por qué no se puede usar un botón

- **Estado**: hecho
- **Depende de**: M00-T28
- **Descripción**: en M00-T28 los formularios dejaron de desactivar botones sin decir por qué («Botones que no se pueden usar», `DESIGN.md`). Quedan los textos legales, los pacientes bloqueados, los pacientes cuyo plazo de conservación ha vencido, el logo de la clínica y las pestañas de la ficha del paciente que todavía no existen (#342).
- **Criterios de aceptación**:
  - [x] Si rellenar o elegir algo lo arregla, el botón se puede pulsar y dice qué falta. Si no, está desactivado con el motivo escrito al lado, también para el teclado y el lector de pantalla
  - [x] Pulsar «Destruir los seleccionados» o «Bloquear los seleccionados» sin nadie elegido solo dice qué falta: no selecciona a nadie ni abre la confirmación. La confirmación y las comprobaciones del backend no cambian. Con tests
  - [x] De un paciente que todavía no se puede destruir se dice el motivo y, si se conoce, desde qué fecha se podrá
  - [x] La ficha del paciente no enseña partes sin hacer
  - [x] `NOT_CHANGED_YET`, de `frontend/scripts/design-rules.test.mjs`, queda vacía (se ha quitado)
  - [x] Los permisos no cambian: decide el backend
  - [x] Las páginas de la guía afectadas, al día (ninguna: «Privacidad», el logo y la ficha todavía no tienen página)
- **Nota (decidido por Cristhian)**: la columna «Se puede destruir desde» pasa a ser «Fin del plazo de bloqueo», porque con una retención legal activa esa fecha no basta. Las citas de un paciente desde su ficha son M06-T09.

### M00-T31 · La aplicación se cierra sola cuando se pierde el acceso a la clínica

- **Estado**: en curso
- **Depende de**: M02-T03, M02-T07
- **Descripción**: la aplicación comprueba cada minuto, y al volver a la pestaña, que el usuario conserva el acceso a la clínica en la que trabaja y sus roles. Si ya no lo tiene, se cierra sola y le explica qué ha pasado.
- **Criterios de aceptación**:
  - [ ] La comprobación no alarga la sesión: un ordenador sin nadie delante se desconecta igual por inactividad. Con test
  - [ ] Solo cierra cuando el servidor confirma que ya no hay acceso: un corte de red, un 429 o un 5xx no echan a nadie ni le hacen perder lo que escribe
  - [ ] Al cerrar se borra todo (datos en memoria, buscador, diálogos y panel de Ayuda), sin preguntar por los cambios sin guardar. «Atrás» no lo recupera. Un mensaje explica qué ha pasado, sin datos de pacientes
  - [ ] Cubre también el cambio de rol y la suspensión de la clínica
  - [ ] Quien pierde una de sus clínicas sigue trabajando en las demás
  - [ ] La petición es ligera: no escribe en la auditoría ni gasta de forma apreciable el límite de peticiones. Con varias pestañas, se cierran todas
  - [ ] Cualquier respuesta que confirme la pérdida del acceso hace lo mismo al momento. Un 403 por un permiso concreto no cierra nada
  - [ ] Tests unitarios y de extremo a extremo con dos sesiones
