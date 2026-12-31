# M03 · Entorno de pruebas y despliegue continuo

**Objetivo**: tener la app desplegada en el servidor de casa y en Vercel con cada fusión en `main`, accesible por HTTPS, para probar de extremo a extremo y recibir webhooks.
**Depende de**: M02
**Infra**: servidor Ubuntu 24.04 con Docker 29 (ya instalados), Cloudflare, Vercel
**Dominio**: temporal (`crisbr.es`); el definitivo será `dentasoft.app`. Todo hostname se configura por variables; para cambiarlo, sigue [`docs/operaciones/cambio-de-dominio.md`](../operaciones/cambio-de-dominio.md)
**Solo datos inventados**: este entorno nunca tiene datos de pacientes reales.

## Hostnames actuales (dominio temporal)

| Servicio | URL |
| --- | --- |
| Frontend | `https://dentasoft-staging.crisbr.es` |
| API | `https://dentasoft-api-staging.crisbr.es` |
| Keycloak | `https://dentasoft-auth-staging.crisbr.es` |

## Tareas

### M03-T01 · Endurecer el servidor de casa

- **Estado**: hecho
- **Depende de**: —
- **Descripción**: usuario sin root en el grupo `docker`, SSH solo con clave, `ufw` (SSH solo desde la red local), `fail2ban` y actualizaciones automáticas de seguridad.
- **Nota**: el criterio del puerto 22 se cumple en `ufw`, con dos excepciones por reglas que van antes que las suyas (ver `docs/operaciones/servidor-de-casa.md`). Tailscale se queda en el servidor, así que SSH también es accesible desde la tailnet, siempre con clave: excepción aceptada. Los contenedores que ya estaban en el servidor publican puertos en todas las interfaces: se revisan en M03-T02.
- **Criterios de aceptación**:
  - [x] No se trabaja como `root` y `PasswordAuthentication no`
  - [x] Solo el puerto 22 abierto y solo para la red local

### M03-T02 · Compose de pruebas

- **Estado**: hecho
- **Depende de**: M00-T04, M00-T07
- **Descripción**: `infra/compose.staging.yml` con la imagen de GHCR, Keycloak en modo `start`, reinicio automático y `.env.staging` fuera de Git con secretos aleatorios.
- **Nota (M02-T01)**: Keycloak arranca con `start --import-realm` y las variables `DENTASOFT_*` del realm (ver `infra/README.md`, «Realm de Keycloak»), y sin montar `keycloak/local/` (usuarios de prueba). `--import-realm` solo crea el realm si no existe: los cambios posteriores del JSON no llegan a pruebas por sí solos. Hay que valorar si conviene usar [keycloak-config-cli](https://github.com/adorsys/keycloak-config-cli) para aplicar los cambios del realm sin borrarlo (revisando sus opciones `import.managed.*` y `import.remote-state.*`, que deciden si borra lo que no está en el fichero, para que nunca toque los usuarios ni las organizaciones que crea la aplicación). Hasta decidirlo, los cambios se aplican a mano en la consola y en el JSON.
- **Nota (M03-T02)**: de momento solo para la red de casa, con un proxy propio (Caddy) como único servicio expuesto, SeaweedFS en una red interna y sin `keycloak-config-cli` (issue #180). El frontend se sirve desde su propia imagen. Ver el [ADR 0021](../adr/0021-entorno-de-pruebas-en-el-servidor-de-casa.md) y [`docs/operaciones/entorno-de-pruebas.md`](../operaciones/entorno-de-pruebas.md). Los contenedores antiguos del servidor que publican en todas las interfaces quedan en el issue #181.
- **Nota (cierre)**: el arranque desde cero se comprobó en local con las imágenes de la rama y el mismo comando de Compose que lanza `infra/staging/desplegar.sh`. El script, que solo corre en Linux, se ha ejecutado en el servidor con `--dry-run`: su arranque real aún no se ha ejecutado nunca. El primer arranque real se hace después de fusionar, porque la imagen del frontend se publica en GHCR al fusionar en `main`. Ese día se genera el `.env.staging` definitivo con `generar-env.sh` y se guardan sus secretos en el gestor de contraseñas. Pasos en [`docs/operaciones/entorno-de-pruebas.md`](../operaciones/entorno-de-pruebas.md).
- **Criterios de aceptación**:
  - [x] El stack arranca desde cero con un solo comando
  - [x] Secretos generados con `openssl rand` y guardados en el gestor de contraseñas
  - [x] En pruebas, el almacenamiento S3 es un bucket de un proveedor externo (no SeaweedFS). Si se reutilizara SeaweedFS, ningún puerto interno sin autenticación debe ser accesible fuera de su red (ver hallazgo de la revisión de M00-T03, [PR #96](https://github.com/Crisbr10/dentasoft/pull/96), y `infra/README.md`)

### M03-T03 · Cloudflare Tunnel y Access

- **Estado**: aplazado
- **Depende de**: M03-T02
- **Descripción**: túnel `cloudflared` como contenedor, hostnames públicos de la tabla y Cloudflare Access para `/admin` de Keycloak.
- **Nota (aplazada, 2026-12-04)**: para probar desde fuera de casa se usa Tailscale (M03-T08), no Cloudflare. Cloudflare Tunnel queda para cuando una clínica externa tenga que entrar con un navegador. Mientras tanto no hay URL pública del entorno de pruebas: M07 la necesita para los webhooks de WhatsApp y Resend. El issue #27 sigue abierto.
- **Criterios de aceptación**:
  - [ ] API y Keycloak responden por HTTPS sin abrir puertos en el router
  - [ ] La consola de administración de Keycloak pide autenticación de Cloudflare Access

### M03-T04 · Despliegue automático

- **Estado**: hecho
- **Depende de**: M03-T02, M00-T07
- **Descripción**: el servidor consulta GitHub con un servicio y un temporizador de systemd, con un usuario propio sin `sudo`, y despliega el último commit de `main` con `ci-ok` en verde. Antes verifica con `cosign` que las dos imágenes de ese commit las generó la CI desde `main` (attestation de procedencia). No hay runner autoalojado.
- **Nota (M03-T04)**: el plan preveía un runner autoalojado, con el criterio «El runner solo atiende a este repositorio privado». El repositorio ahora es público, y un runner propio podría ejecutar en el servidor, con Docker, el código de un pull request de un fork. Ver el [ADR 0023](../adr/0023-despliegue-automatico-por-consulta.md) y [`docs/operaciones/entorno-de-pruebas.md`](../operaciones/entorno-de-pruebas.md#despliegue-automático).
- **Nota (cierre)**: todo se comprobó con pruebas que ejecutan los scripts de verdad en contenedores Ubuntu 24.04 desechables, con GitHub, el registro y `cosign` simulados (`probar-despliegue.sh`), y con el instalador y el servicio bajo systemd (`probar-instalacion.sh`). La verificación con `cosign` se probó además con una attestation real de GitHub, también en el servidor. Dos cosas solo pueden ocurrir después de fusionar: el paso de attestation de la CI, que solo corre en `main`, y la instalación en el servidor, porque el instalador clona `main`, que debe traer ya el script. Ese día se ejecuta el instalador, primero con `--dry-run`, y se observa el primer despliegue automático; el resultado se anota en el issue #28. Pasos en [`docs/operaciones/entorno-de-pruebas.md`](../operaciones/entorno-de-pruebas.md#despliegue-automático).
- **Criterios de aceptación**:
  - [x] Fusionar en `main` despliega en pruebas sin intervención cuando `ci-ok` está en verde
  - [x] Solo se despliegan imágenes cuya attestation demuestra que las generó la CI de este repositorio desde `main` en ese commit
  - [x] Si la verificación o el arranque fallan, el entorno sigue con la versión anterior
  - [x] En el servidor no hay runner ni nada que escuche: despliega un usuario propio, sin `sudo` y sin credenciales de GitHub
  - [x] Cada despliegue queda registrado (commit y resultado) sin secretos, y el despliegue automático se puede pausar

### M03-T05 · Frontend en Vercel

- **Estado**: aplazado
- **Depende de**: M00-T05
- **Descripción**: proyecto Vercel con *Root Directory* `frontend`, *Ignored Build Step* para cambios fuera de `frontend/`, configuración `staging` y dominio `dentasoft-staging.crisbr.es`; redirect URIs y orígenes en Keycloak y CORS del backend.
- **Nota (aplazada, 2026-12-05)**: en pruebas el frontend ya se sirve desde su propia imagen en el servidor de casa ([ADR 0021](../adr/0021-entorno-de-pruebas-en-el-servidor-de-casa.md)), y la API y Keycloak no tienen URL pública: solo se llega a ellos desde la red de casa o por Tailscale (M03-T08). Si el frontend se publica en Vercel o sigue en su imagen se decide al planificar producción (M13). El issue #29 sigue abierto.
- **Nota (M00-T25)**: el build del frontend lee también `docs/guia/`. Al retomarla, el proyecto tiene que incluir los ficheros de fuera de *Root Directory*, y el *Ignored Build Step* tiene que mirar también `docs/guia/`.
- **Criterios de aceptación**:
  - [ ] Login completo desde Vercel contra Keycloak de pruebas
  - [ ] Los previews de PR funcionan con el patrón de redirect URI acotado

### M03-T06 · Copias y monitorización

- **Estado**: hecho
- **Depende de**: M03-T02
- **Descripción**: `pg_dump` nocturno comprimido a otro destino, prueba de restauración documentada y Uptime Kuma con avisos.
- **Nota (cierre, 2026-12-05)**: instalado y comprobado en el servidor ese día: primera copia `2026-12-05T135621Z`, primer simulacro de restauración desde el PC a las 14:28 UTC (anotado en la guía) y aviso por Telegram al pausar Keycloak. Quedan aparte tres avisos menores de la revisión (issue #196) y que `desplegar.sh --dry-run` avise de un autoheal ajeno que vigile todos los contenedores (issue #197).
- **Nota (M03-T06)**: las copias incluyen la base de Keycloak y el volumen de Caddy, se cifran con `age` antes de llegar al disco (la clave privada no está en el servidor) y van al RAID1 del servidor; la copia fuera de casa es M03-T09. Además de Uptime Kuma, healthchecks.io avisa si el servidor entero, las copias o el propio Uptime Kuma dejan de dar señal. Ver el [ADR 0025](../adr/0025-copias-cifradas-y-monitorizacion-del-entorno-de-pruebas.md) y [`copias-y-monitorizacion.md`](../operaciones/copias-y-monitorizacion.md).
- **Criterios de aceptación**:
  - [x] Restauración probada al menos una vez y anotada
  - [x] Aviso si la API o Keycloak caen más de 5 minutos

### M03-T07 · Tests de extremo a extremo con Playwright

- **Estado**: hecho
- **Depende de**: M03-T02, M02-T08
- **Descripción**: tests de extremo a extremo con Playwright contra el stack completo (backend, frontend, Keycloak real y Mailpit) levantado con Docker Compose en la CI. El primer caso es de humo: el bundle de producción del frontend arranca en un navegador real y pinta el login sin errores en la consola (el test de humo de #171 corre en jsdom y no cubre el build optimizado). El siguiente recorre el flujo de M02-T08: crear clínica → invitar administrador → el administrador invita a un odontólogo, aceptando cada invitación desde el email de Mailpit, con su contraseña y su OTP. Playwright es una dependencia nueva: se justifica en el PR (licencia, mantenimiento y vulnerabilidades).
- **Criterios de aceptación**:
  - [x] El bundle de producción arranca en un navegador real y pinta el login sin errores en la consola
  - [x] El flujo pasa en la CI con datos de prueba inventados y secretos solo de prueba por variables de entorno
  - [x] Un fallo deja en la CI las trazas y capturas de Playwright como artefacto

### M03-T08 · Acceso al entorno de pruebas por Tailscale

- **Estado**: hecho
- **Depende de**: M03-T02
- **Descripción**: el servidor hace de subnet router de Tailscale y anuncia solo dos rutas `/32`, la suya (`192.168.0.22/32`) y la del router (`192.168.0.1/32`), no toda la red de casa. Split DNS de `home.arpa` hacia el router en el panel de Tailscale y ACL que limitan el acceso a los dispositivos de Cristhian, al 443 del servidor y al 53 del router. Sin cambios en el compose ni en el proxy.
- **Nota (M03-T08)**: el servidor ya era *exit node* y lo sigue siendo. `ufw` no necesitó ninguna regla. En casa, un dispositivo que acepta las rutas llega al servidor y al router por la tailnet: los que están siempre en casa no las aceptan, y el móvil desconecta Tailscale o sus subredes. Ver el [ADR 0022](../adr/0022-acceso-al-entorno-de-pruebas-por-tailscale.md) y [`docs/operaciones/entorno-de-pruebas.md`](../operaciones/entorno-de-pruebas.md#acceso-desde-fuera-de-casa-tailscale).
- **Criterios de aceptación**:
  - [x] Desde fuera de casa, con Tailscale, los tres nombres resuelven y el login funciona sin abrir puertos en el router
  - [x] Por esas rutas solo responden el 443 del servidor y el 53 del router: ningún otro puerto ni equipo de la red de casa
  - [x] Lo que ya se usaba por la tailnet (SSH al servidor, Portainer, MinIO, pgAdmin) sigue funcionando
  - [x] Desde casa, el PC con las rutas aceptadas sigue llegando a la app
  - [x] Documentados la política de Tailscale (sin datos personales), la regla de `ufw` si hace falta y cómo instalar la CA de Caddy en Android

### M03-T09 · Segunda copia cifrada fuera de casa (UE)

- **Estado**: aplazado
- **Depende de**: M03-T06
- **Descripción**: las copias cifradas del RAID1 (M03-T06, [ADR 0025](../adr/0025-copias-cifradas-y-monitorizacion-del-entorno-de-pruebas.md)) se replican cada noche a un almacenamiento de objetos en la UE (Hetzner, OVHcloud o Scaleway). El servidor usa una credencial que solo puede añadir: no puede borrar ni sobrescribir copias (versionado u *object lock*), para que quien entre en el servidor no las destruya. La retención la aplica el proveedor. Se elige la herramienta (`rclone` o `restic`) y se justifica en un ADR.
- **Nota**: **tiene que estar hecha antes de que el entorno tenga datos reales**. El RAID1 cubre el fallo de un disco, no un robo, un incendio ni un borrado. Las copias ya salen cifradas con `age`, así que el proveedor nunca ve datos en claro. Sirve de ensayo para M13-T04.
- **Nota (aplazada, 2026-12-05)**: se hará junto a M13 (con M13-T04), antes de cargar datos reales y nunca después. Hasta entonces el entorno de pruebas sigue solo con datos inventados y con las copias del RAID1. Para que no se quede atrás, M13-T07 «Puesta en marcha de la primera clínica» depende de esta tarea. El issue #195 sigue abierto.
- **Criterios de aceptación**:
  - [ ] Cada copia nocturna está también en el almacenamiento remoto, y un fallo de la réplica avisa
  - [ ] Con la credencial del servidor no se puede borrar ni sobrescribir una copia remota
  - [ ] Simulacro de restauración hecho desde una copia remota y anotado

### M03-T10 · Copias de los documentos (SeaweedFS)

- **Estado**: aplazado
- **Depende de**: M03-T06, M05-T02
- **Descripción**: las copias del entorno de pruebas (M03-T06, [ADR 0025](../adr/0025-copias-cifradas-y-monitorizacion-del-entorno-de-pruebas.md)) incluyen los documentos guardados en SeaweedFS desde M05-T02: `copias.sh` los copia cifrados con `age` como el resto, y `restaurar.sh` los repone. Los objetos ya van cifrados con la clave maestra `DENTASOFT_S3_SSE_KEK`, que no va en ninguna copia: restaurar exige tenerla, como exige las claves `DENTASOFT_CRYPTO_*` ([ADR 0032](../adr/0032-almacenamiento-de-documentos-en-s3.md)).
- **Nota (aplazada, 2026-12-09)**: se hará junto a M13, con M03-T09, antes de cargar datos reales y nunca después. Hasta entonces el entorno de pruebas solo guarda documentos inventados. Para que no se quede atrás, M13-T07 «Puesta en marcha de la primera clínica» depende de esta tarea.
- **Criterios de aceptación**:
  - [ ] La copia nocturna incluye los documentos de SeaweedFS, cifrados con `age`
  - [ ] Simulacro de restauración de un documento hecho y anotado, con la clave maestra del gestor de contraseñas
