# 0023 — Despliegue automático en pruebas por consulta desde el servidor, no con un runner propio

Fecha: 2026-12-04 · Estado: aceptada

## Contexto

El plan preveía desplegar en el entorno de pruebas (ADR 0021) con un runner autoalojado de GitHub Actions en el servidor de casa (M03-T04), con el criterio «el runner solo atiende a este repositorio privado».

- **El repositorio ahora es público.** GitHub desaconseja los runners propios en repositorios públicos: un pull request desde un fork puede pedir ese runner y ejecutar su código en la máquina.
- **La aprobación de los pull requests de forks solo se pide a quien contribuye por primera vez** (`first_time_contributors`). Bastaría un pull request de alguien que ya contribuyó.
- **El runner tendría Docker**, que en el servidor equivale a `root`.
- **Todo lo que hace falta para desplegar es público**: el repositorio, el resultado de `ci-ok` y las imágenes de GHCR se leen sin credenciales.
- **No todos los commits de `main` tenían imágenes.** La CI solo publicaba la imagen de la parte que cambiaba, sin ninguna prueba de quién la había construido.

## Decisión

- **El servidor pregunta; nadie entra.** Un temporizador de systemd ejecuta cada 5 minutos [`infra/staging/despliegue-automatico.sh`](../../infra/staging/despliegue-automatico.sh). No hay runner, ni webhook, ni puerto abierto.
- **Sin credenciales de GitHub en el servidor.** La API y el registro se consultan en anónimo. Si algún día hiciera falta un token, sería de solo lectura, fuera de Git y con modo `600`.
- **Se despliega el último commit de `main` con `ci-ok` en verde**, emitido por GitHub Actions, y que descienda del commit desplegado: el entorno solo avanza.
- **En `main`, la CI construye siempre las dos imágenes y atestigua su procedencia** (`actions/attest`, SLSA). La attestation la guarda GitHub y es pública.
- **Antes de arrancar una imagen se verifica su attestation con `cosign`**, fijado por etiqueta y digest en `infra/staging/imagenes.env`. Se comparan sin expresiones regulares:
  - la identidad del certificado: `https://github.com/<propietario>/<repositorio>/.github/workflows/ci.yml@refs/heads/main`;
  - el emisor: `https://token.actions.githubusercontent.com`;
  - el commit del certificado, igual al que se despliega;
  - el digest que el registro da a la etiqueta de ese commit.
- **Se arranca exactamente lo verificado**: las imágenes se pasan a `desplegar.sh` fijadas por ese digest.
- **El clon queda en el commit exacto verificado**, no en lo que `main` tenga en ese momento. Antes de ejecutar nada del repositorio se comprueba que `HEAD` es ese commit y que no hay cambios locales.
- **Si algo falla antes de arrancar, no cambia nada**: el clon vuelve al commit anterior. **Si falla el arranque**, se arranca una vez la versión anterior, fijada por digest, y ese commit no se reintenta. **Si eso también falla**, el despliegue automático se pausa solo.
- **Nunca dos despliegues a la vez**: el temporizador y `desplegar.sh` a mano comparten un bloqueo (`flock`) junto al fichero de secretos.
- **Usuario propio, `dentasoft-deploy`**: sin `sudo`, sin contraseña y con shell `nologin`. La unidad lleva `NoNewPrivileges`, `ProtectSystem=strict` con `ReadWritePaths` solo en su directorio, `PrivateTmp` y `ProtectHome`.
- **Registro y pausa**: cada despliegue o rechazo deja una línea (fecha, commit, resultado), sin secretos y con rotación. `pausar`, `reanudar` y `estado` no necesitan `sudo`.

## Consecuencias

- Fusionar en `main` despliega en pruebas sin intervención, con un retraso de hasta 5 minutos tras terminar la CI.
- **La confianza está en `main`.** El script se actualiza con cada despliegue, así que quien fusiona en `main` ejecuta código en el servidor. Lo protege el ruleset de `main` ([integracion-continua.md](../operaciones/integracion-continua.md#protección-de-main)): pull request obligatorio, `ci-ok` de GitHub Actions y ninguna excepción, tampoco para administradores. Comprobado el 2026-12-04: `bypass_actors` vacío y `current_user_can_bypass: never`.
  - Un administrador del repositorio puede cambiar o desactivar el ruleset. Ninguna regla lo impide: la cuenta que fusiona debe usarse sabiendo eso.
- **El usuario propio no es una barrera de seguridad.** Está en el grupo `docker`, que equivale a `root`. Separa ficheros y limita accidentes. Lo que protege el servidor es que no entra nada, que no hay credenciales y que solo se arranca lo que construyó la CI desde `main`.
- **Una attestation pedida desde un pull request no sirve**: su certificado nombra la referencia de ese pull request, no `refs/heads/main`.
- **Volver a la versión anterior no deshace una migración de Flyway** que la versión nueva ya aplicó. En pruebas, con datos inventados, se acepta.
- Cada fusión construye las dos imágenes aunque su parte no cambie: más minutos de CI, gratuitos en un repositorio público.
- El clon y `.env.staging` pasan a ser del usuario `dentasoft-deploy`. Un despliegue a mano se hace con ese usuario y con el automático en pausa.
- Las unidades de systemd se copian a `/etc/systemd/system` al instalar: un cambio en ellas no llega solo, hay que volver a ejecutar el instalador.
- El despliegue depende de la API de GitHub, de GHCR y de la raíz de confianza de Sigstore. Si alguno no responde, no se despliega y se reintenta en la siguiente pasada.
- El criterio de aceptación de M03-T04 cambia: ya no hay runner.

## Alternativas descartadas

- **Runner autoalojado**: ejecuta en el servidor lo que GitHub le envíe, incluido el código de un pull request, y con Docker.
- **Runner efímero o con aprobación de todos los pull requests**: reduce el riesgo, pero lo deja a un clic, y registrar runners efímeros exige en el servidor una credencial con permisos de administración del repositorio.
- **Webhook hacia el servidor**: necesita una URL pública, que hoy no existe (M03-T03 está aplazada), y un secreto compartido.
- **Watchtower o una etiqueta `latest`**: despliega lo que haya en el registro, sin comprobar la CI ni quién lo construyó.
- **`gh attestation verify`**: habría que instalar `gh` en el servidor. `cosign`, fijado por digest y sin instalar nada, hace la misma verificación; se probó con una attestation real.
- **Buscar hacia atrás la última imagen de cada parte**: mezcla commits distintos y complica el script. Construir siempre las dos es más simple.
- **`git pull --ff-only`**: desplegaría el `main` de ese instante, que puede ser más nuevo que el commit verificado.
