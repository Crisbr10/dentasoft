# Integración continua

La CI corre en GitHub Actions. Este documento explica qué comprueba, qué bloquea una fusión en `main` y cómo se mantiene.

## Workflows

| Fichero | Cuándo | Qué hace |
| --- | --- | --- |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | Cada PR y cada push a `main` | Filtro por rutas, gitleaks, backend, frontend, scripts, server, staging, e2e, guide, `ci-ok` y, en `main`, las imágenes del backend y del frontend |
| [`.github/workflows/codeql.yml`](../../.github/workflows/codeql.yml) | Cada PR, cada push a `main` y los lunes | CodeQL de Java y TypeScript (`security-extended`) |
| [`.github/dependabot.yml`](../../.github/dependabot.yml) | Los lunes | Actualizaciones de Actions, Maven, npm (`frontend/` y `e2e/`) y las imágenes base de los tres Dockerfile |

### Jobs de `ci.yml`

- **`changes`**: decide qué partes cambiaron. `backend` corre si cambia `backend/**`; `frontend`, si cambia `frontend/**`; `scripts`, si cambia `scripts/**`, `.claude/**` o `infra/e2e/stack.sh`; `server`, si cambia `infra/servidor/**`; `staging`, si cambia `infra/staging/**`, `infra/keycloak/**`, `infra/postgres/**`, `infra/compose.restauracion.yml`, `infra/compose.monitor.yml`, `infra/compose.yml`, `infra/compose.staging.yml` o `infra/.env.example`. Los cinco corren si cambia el propio `ci.yml`.
- **`secrets`**: gitleaks sobre **todo** el historial, en cada ejecución. Tarda segundos y también detecta un secreto que se añadió y se quitó dentro del mismo PR.
  - Un falso positivo, como el nombre de una variable que acaba en `SECRET_KEY`, se marca en su línea con el comentario `gitleaks:allow`.
  - Si ya está en un commit publicado, su huella (`commit:fichero:regla:línea`) va además en [`.gitleaksignore`](../../.gitleaksignore), porque gitleaks revisa también los commits del PR. Nunca se añade así un secreto real: se cambia y se quita del historial.
- **`backend`**: `mvnw verify` (compilación, tests unitarios y de integración con Testcontainers, y formato).
- **`frontend`**: `pnpm install --frozen-lockfile`, `pnpm audit --audit-level high`, `format:check`, `lint`, `test` y `build`. El build usa dominios reservados `.test` (ADR 0006).
- **`scripts`**: los tests de Pester de `scripts/` (todos los `*.Tests.ps1`), en Windows con Windows PowerShell 5.1, como se ejecutan en local. Usa Pester 3.4.0, el que trae Windows y para el que está escrita la sintaxis de los tests (`Should Be`); lo importa por versión porque la imagen del runner puede traer también Pester 5, que no la admite. Falla si falla algún test o si no encuentra ninguno. Los tests usan ficheros `.env` de prueba: no leen `infra/.env` ni necesitan secretos. En local: `Invoke-Pester .\scripts`. También ejecuta los tests del hook de Claude Code que protege el equipo de desarrollo ([`AGENTS.md`](../../AGENTS.md#protección-del-equipo)); en local, `node --test ".claude/hooks/*.test.mjs"`.
- **`server`**: `shellcheck` sobre `infra/servidor/*.sh` y `probar-endurecer.sh`, que ejecuta de verdad el script de endurecimiento en dos contenedores Ubuntu 24.04 desechables (uno privilegiado, porque systemd y `ufw` lo necesitan). No cambia nada en el runner. Ver [`servidor-de-casa.md`](servidor-de-casa.md). En local: `bash infra/servidor/probar-endurecer.sh`.
- **`staging`**: `shellcheck` sobre `infra/staging/*.sh`, la comparación de versiones de imágenes con las de local y `probar.sh`, que ejecuta de verdad los scripts del entorno de pruebas en un contenedor Ubuntu 24.04 desechable y revisa la configuración de Compose (puertos publicados, redes, límites de memoria e imágenes fijadas). No arranca el entorno: `desplegar.sh` solo corre con `--dry-run` o se detiene en sus comprobaciones. También ejecuta `probar-despliegue.sh` (el despliegue automático, con GitHub, el registro y `cosign` simulados) y `probar-instalacion.sh` (su instalador, en un contenedor con systemd). Y las copias y la monitorización: `probar-copias.sh` (copia cifrada, verificación, simulacro de restauración, Uptime Kuma y latido, con contenedores reales) y `probar-instalacion-copias.sh` (su instalador y sus unidades). Ver [`entorno-de-pruebas.md`](entorno-de-pruebas.md) y [`copias-y-monitorizacion.md`](copias-y-monitorizacion.md). En local: `bash infra/staging/probar.sh`.
- **`e2e`**: los tests de extremo a extremo con Playwright ([más abajo](#tests-de-extremo-a-extremo)). Corre si cambia `e2e/**`, `docs/guia/capturas/**`, `backend/**`, `frontend/**`, `infra/e2e/**`, `infra/keycloak/**`, `infra/postgres/**`, los tres ficheros de Compose que usa, el `Caddyfile` o las imágenes de pruebas, `infra/.env.example` o el propio `ci.yml`.
- **`guide`**: compara la guía de uso con el código (`frontend/scripts/guide`), sin compilar el frontend. Corre si cambia `docs/guia/**`, `docs/plan/**`, `messages.properties` del backend o el propio `ci.yml`. Si cambia el frontend, esos mismos tests ya van en el job `frontend`. Ver [`docs/guia/README.md`](../guia/README.md#qué-se-comprueba). Si solo cambia `docs/guia/permisos-de-cada-rol.md`, corre también el job `backend`, pero únicamente con los tests que comparan esa página con los permisos del backend.
- **`image`**: construye la imagen del backend y la escanea con Trivy. En un PR corre si cambió el backend y no publica nada: así un PR que rompe la imagen (por ejemplo, una actualización de Dependabot de la imagen base) falla antes de fusionarse. En push a `main` corre **siempre**, la publica en GHCR y atestigua su procedencia ([más abajo](#attestation-de-procedencia)).
- **`frontend-image`**: lo mismo para el frontend. Además de construir y escanear la imagen, la prueba: `frontend/docker/probar-imagen.sh` arranca el contenedor y le pregunta por HTTP.
- **`ci-ok`**: el **único check obligatorio**. Corre siempre y falla si algún job del que depende ha fallado o se ha cancelado. Los jobs saltados por el filtro no lo bloquean, así que un PR que solo toca el frontend no espera al backend.

## Imagen del backend

Al fusionar en `main`, cambie o no el backend, se publica `ghcr.io/<propietario>/dentasoft-backend:<sha-del-commit>`. Solo se usa la etiqueta del commit: nunca se reutiliza, así que un despliegue sabe exactamente qué código ejecuta. No hay `latest`.

Trivy sigue la misma política que en local ([backend/README.md](../../backend/README.md#escaneo-de-vulnerabilidades)): las vulnerabilidades críticas impiden publicar la imagen y las altas se listan en el log para revisarlas.

El escaneo también corre en los PR que tocan el backend, así que una vulnerabilidad crítica nueva en la imagen base o en una dependencia bloquea esos PR aunque no tengan relación con ella. Lo normal es actualizar la imagen o la dependencia. Si no hay versión corregida, se hace una excepción temporal en [`backend/.trivyignore`](../../backend/.trivyignore): un CVE por línea, precedido de un comentario con el issue que la justifica y la fecha de revisión. Las bases de datos de Trivy se descargan una vez por ejecución, con 3 reintentos ante un fallo transitorio del registro.

## Imagen del frontend

Al fusionar en `main`, cambie o no el frontend, se publica `ghcr.io/<propietario>/dentasoft-frontend:<sha-del-commit>`, con las mismas reglas que la del backend: solo la etiqueta del commit, sin `latest`, y Trivy bloquea las vulnerabilidades críticas (excepciones temporales en [`frontend/.trivyignore`](../../frontend/.trivyignore)). La imagen no lleva ningún dominio: lee sus URL al arrancar ([frontend/README.md](../../frontend/README.md#imagen-de-contenedor)).

En `main` se publican siempre las dos imágenes, así que **cada commit de `main` tiene las dos**, con su attestation: el despliegue automático usa las del commit que despliega. En un PR solo se construye la imagen de la parte que cambia, y no se atestigua.

### Caché de la construcción

Cada construcción de la imagen descargaba de Maven Central la distribución de Maven y todas las dependencias, y Maven Central a veces responde HTTP 429 (demasiadas peticiones) a los runners de GitHub ([#144](https://github.com/Crisbr10/dentasoft/issues/144)). Para evitarlo:

- El [`Dockerfile`](../../backend/Dockerfile) descarga Maven, los plugins y las dependencias en una capa propia que solo depende del Maven Wrapper y de `pom.xml`. Esa capa ejecuta la misma build sobre una aplicación vacía, porque `dependency:go-offline` no descarga todo (por ejemplo, los procesadores de anotaciones del compilador). La compilación del código va después y **sin red** (`--network=none`, `--offline`): si a la capa le faltara algo, la build falla en lugar de descargarlo cada vez.
- El job `image` construye con Buildx (`docker/setup-buildx-action` y `docker/build-push-action`) y guarda las capas de todas las etapas en la caché de GitHub Actions (`type=gha`, `mode=max`, ámbito `backend-image`). Si la caché no responde, la build sigue sin ella: un fallo al leerla solo deja una build sin caché (BuildKit lo hace así por defecto), y un fallo al guardarla tampoco hace fallar el job (`ignore-error=true` en `cache-to`). Ese fallo solo aparece como aviso en el log de la build: si `main` dejara de guardar la caché, las builds volverían a descargarlo todo. Los PR leen la caché que escribe `main`; la de un PR solo la reutilizan las siguientes ejecuciones de ese PR.
- Un cambio de código reutiliza la capa. Vuelven a descargar las dependencias, una vez por rama: un cambio de `pom.xml` o del wrapper, una actualización de la imagen base del JDK (Dependabot) y que GitHub haya borrado la caché (tras 7 días sin usarse o al pasar de los 10 GB del repositorio; cada PR del backend guarda unos 650 MB).
- La imagen no lleva atestaciones (`provenance` y `sbom` desactivados) y el registro de la build no se sube como artefacto: la imagen es la misma que con `docker build`.

En local, `docker build -t dentasoft-backend:local backend` funciona igual y usa la caché de capas de Docker de la misma forma. La diferencia con la antigua caché `--mount=type=cache` es que un cambio de `pom.xml` vuelve a descargar todas las dependencias, no solo las nuevas. Para forzar una descarga limpia: `docker build --no-cache`.

## Tests de extremo a extremo

El job `e2e` levanta el stack completo con Docker Compose y lo recorre con un navegador: login con contraseña y OTP, alta de una clínica e invitaciones aceptadas desde el email. Qué prueba cada test y cómo ejecutarlos en local está en [`e2e/README.md`](../../e2e/README.md); las decisiones, en el [ADR 0024](../adr/0024-tests-de-extremo-a-extremo-con-playwright.md).

- **Qué construye**: las imágenes del backend y del frontend de ese commit y la de los tests (`e2e/Dockerfile`, con Playwright y Chromium). Lee la caché de los jobs `image` y `frontend-image`, sin escribir en ella, y guarda la suya en el ámbito `e2e-image`.
- **No espera a `backend` ni a `frontend`**: corre a la vez que los tests unitarios.
- **Nada sale del runner**: el stack no publica puertos, los correos van a Mailpit y las contraseñas se generan en cada ejecución.
- **Reintentos**: como mucho uno por test. Un test que pasa al reintentar aparece como *flaky* en el log del paso `Test` y en la anotación «Playwright Run Summary» del job. El job queda en verde, pero ese test hay que arreglarlo.
- **Si falla**: el job imprime los logs del stack y sube el artefacto `playwright-report` (informe HTML, trazas y capturas de los intentos fallidos), que se borra a los 7 días. Es público, como el repositorio: solo contiene datos inventados y contraseñas de un stack que ya no existe.
- **Capturas de la guía desactualizadas**: no hacen fallar el job. Salen como avisos «Captura de la guía desactualizada» en las anotaciones y en el resumen de la ejecución, con la página, el paso y un enlace a `capturas-desactualizadas.html` (30 días), que se abre en el navegador y enseña la imagen de la guía y la de ahora. Desde la terminal: `gh run view <id>`. Decisión en el [ADR 0045](../adr/0045-capturas-y-comprobaciones-de-la-guia.md).
- **Dependencias**: `pnpm audit --audit-level high` sobre `e2e/`, con las mismas reglas que el del frontend.

## Attestation de procedencia

Cada fusión en `main` publica las dos imágenes, aunque su parte no haya cambiado, y genera para cada una una attestation de procedencia (SLSA) con `actions/attest`. El despliegue automático del entorno de pruebas ([ADR 0023](../adr/0023-despliegue-automatico-por-consulta.md)) despliega un commit con las dos imágenes de ese mismo commit, y solo si la attestation demuestra que las construyó este workflow desde `main`.

- **Qué dice**: que `ci.yml` de este repositorio, en `refs/heads/main` y en ese commit, construyó ese digest. La firma un certificado de corta duración de Sigstore, emitido con el token OIDC del job.
- **Dónde está**: la guarda GitHub y es pública, como el repositorio. No se añade nada al registro.
- **Permisos**: `id-token: write` y `attestations: write`, solo en los jobs `image` y `frontend-image`.
- **En un PR no se genera.** Una rama del propio repositorio podría pedirla cambiando el workflow, pero su certificado nombraría la referencia de ese PR, y el despliegue solo acepta `refs/heads/main`.
- **Cómo se verifica**: con `cosign`, comparando la identidad, el emisor, el commit y el digest exactos. Ver [`entorno-de-pruebas.md`](entorno-de-pruebas.md#despliegue-automático).

## Protección de `main`

El ruleset está en [`.github/rulesets/main.json`](../../.github/rulesets/main.json) y se aplica con:

```powershell
.\scripts\configurar-github.ps1 -DryRun   # enseña qué haría
.\scripts\configurar-github.ps1
```

El ruleset exige:

- Pull request para todo cambio, fusionado solo con *squash*, y con las conversaciones resueltas. No hace falta aprobación: hoy solo hay una persona en el proyecto.
- El check `ci-ok` en verde, emitido por GitHub Actions (nadie puede falsearlo con un estado manual).
- Que CodeQL no encuentre alertas de seguridad altas o críticas.
- Sin force push ni borrado de la rama. Sin excepciones, tampoco para administradores.

Del ruleset depende también el servidor de pruebas: el despliegue automático ejecuta allí lo que llega a `main` ([ADR 0023](../adr/0023-despliegue-automatico-por-consulta.md)). Comprobado en GitHub el 2026-12-04, con el ruleset activo igual que el fichero: `bypass_actors` vacío y `current_user_can_bypass: never`, así que tampoco la cuenta que fusiona puede saltárselo. Para repetir la comprobación:

```powershell
gh api repos/<propietario>/<repositorio>/rulesets --jq '.[].id'
gh api repos/<propietario>/<repositorio>/rulesets/<id> --jq '{bypass_actors, current_user_can_bypass}'
```

Un administrador del repositorio sí puede cambiar o desactivar el ruleset: ninguna regla lo impide.

El script también deja `GITHUB_TOKEN` en solo lectura por defecto (cada job pide los permisos que necesita), activa el escaneo de secretos de GitHub con protección de push y las alertas y actualizaciones de seguridad de Dependabot.

Todo esto necesita que el repositorio sea **público**: en el plan gratuito, GitHub no permite rulesets ni code scanning en repositorios privados personales. Antes de hacerlo público se pasó gitleaks por todo el historial, incluidas las ramas de los PR (`refs/pull/*`), que GitHub también expone.

## Mantenimiento

- **Actions fijadas por hash**: cada `uses:` lleva el SHA del commit y la versión en un comentario (`# v7.0.1`). Dependabot actualiza los dos. Nunca uses una etiqueta (`@v7`): se puede mover a otro código.
- **Imágenes de herramientas** (gitleaks, Trivy y BuildKit): fijadas por etiqueta y digest en las variables `GITLEAKS_IMAGE`, `TRIVY_IMAGE` y `BUILDKIT_IMAGE` de `ci.yml`. Dependabot no las ve; se actualizan a mano, igual que la versión de Trivy de `backend/README.md`.
- **Imágenes de `infra/`**: salen de variables de `infra/.env.example` (local) y de `infra/staging/imagenes.env` (entorno de pruebas, con etiqueta y digest), así que también se actualizan a mano, en los dos ficheros a la vez. `COSIGN_IMAGE`, que verifica las imágenes antes de desplegarlas, solo está en el segundo. El job `staging` falla si una etiqueta no coincide. La imagen de Mailpit del stack de los tests de extremo a extremo está en `infra/e2e/imagenes.env`, y la compara el job `e2e`.
- **Espera de una semana** (`cooldown`): Dependabot no propone una versión hasta 7 días después de publicarse, para dar tiempo a detectar y retirar una versión comprometida. Las actualizaciones de seguridad no esperan.
- **`pnpm audit` bloquea a propósito**: depende de la base de avisos del registro, así que un aviso alto nuevo sobre una dependencia que ya teníamos hace fallar cualquier PR que toque el frontend, aunque no tenga relación. Lo normal es actualizar la dependencia (Dependabot suele abrir ya el PR de seguridad). Si no hay versión corregida, se hace una excepción temporal añadiendo `--ignore GHSA-xxxx-xxxx-xxxx` al paso *Audit dependencies* de `ci.yml`, con un comentario que enlace el issue que la justifica y la fecha de revisión.
- **Añadir un job obligatorio**: añádelo a `needs` de `ci-ok`. No lo añadas al ruleset: el ruleset solo exige `ci-ok`.
