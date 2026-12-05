# 0025 — Copias cifradas con `age` y monitorización en dos capas del entorno de pruebas

Fecha: 2026-12-05 · Estado: aceptada

## Contexto

El entorno de pruebas del servidor de casa (ADR 0021) no tenía copias ni avisos (M03-T06). Hoy solo guarda datos inventados, pero es el ensayo de lo que producción necesitará con datos de salud (M13-T04, M13-T05), así que se diseña con esas reglas.

- **Lo que no se puede reconstruir** son las dos bases de datos (`dentasoft` y `keycloak`, con usuarios y OTP) y el volumen `caddy-data`, con la autoridad de certificados que ya está instalada en los dispositivos.
- **Todas las tablas de negocio tienen `FORCE ROW LEVEL SECURITY`**: `pg_dump` solo las puede leer como superusuario o con un rol `BYPASSRLS`.
- **El grupo `docker` equivale a `root`** en el servidor (ADR 0023): cualquier cuenta que haga copias con Docker lo es.
- **Nada del entorno es público** (ADR 0022): un vigilante externo no puede entrar a mirar si la API responde.
- **Un vigilante dentro del servidor cae con el servidor.**

## Decisión

### Copias

- **`pg_dump` con `docker exec`, dentro del contenedor de PostgreSQL, como `postgres` por el socket local.** Sin contraseña y sin rol nuevo. `pg_dump` es siempre de la versión del servidor.
- **Cifrado con [`age`](https://age-encryption.org) antes de tocar el disco.** La salida de `pg_dump` pasa por una tubería a un contenedor sin red que cifra para una clave pública. En el destino solo hay ficheros `.age` y sus sumas.
- **La clave privada no está en el servidor.** Se genera en el PC del administrador y se guarda en el gestor de contraseñas y en una copia fuera de línea y fuera de casa.
- **Las hace `dentasoft-deploy`**, el usuario del despliegue, con temporizadores de systemd y el mismo sandbox que su servicio.
- **Destino: el RAID1 del servidor** (`/mnt/raid1`), otro disco que el del sistema. El script se niega a copiar si no está montado.
- **Retención**: la última copia de cada uno de los últimos 7 días y de cada una de las últimas 4 semanas. Solo se poda después de una copia correcta.
- **La imagen de herramientas se construye en el servidor**: la imagen de PostgreSQL ya fijada por digest, más `age` 1.3.2 descargado con suma de comprobación.

### Prueba de restauración, en dos piezas

Restaurar una copia exige la clave privada, y la clave no está en el servidor. La prueba se parte:

| Pieza | Dónde | Qué demuestra |
| --- | --- | --- |
| `copias.sh verificar`, cada semana, tras una copia propia | Servidor, sin clave | Las copias guardadas no han cambiado, la última tiene menos de 26 horas, y un volcado hecho en el momento se restaura en un PostgreSQL desechable igual que el original |
| `restaurar.sh`, a mano | PC del administrador, con la clave | La clave abre una copia real, las dos bases se restauran y coinciden con el manifiesto cifrado, y el volumen de Caddy trae su autoridad |

- **El desechable es otro proyecto de Compose** (`dentasoft-restauracion`): sin puertos, en una red sin salida y con los datos en memoria. Los scripts se niegan a tocar un proyecto con otro nombre.
- **Se compara estructura, no filas**: propietario, extensiones, tablas, políticas e índices, RLS forzado, migraciones de Flyway y la existencia del realm. Ningún valor de una fila llega a un registro.

### Monitorización

- **Uptime Kuma, en su propio proyecto de Compose**, solo en `127.0.0.1:3001` (túnel SSH), con la imagen fijada por digest, sin capacidades, de solo lectura y con 256 MB. Avisa por Telegram.
- **No está en las redes del entorno**: llega a la API y a Keycloak por el proxy y por sus nombres, como un navegador. Confía en la autoridad de Caddy con una copia de su certificado raíz (solo el público).
- **healthchecks.io cubre lo que Uptime Kuma no puede**: el servidor le envía una señal cada minuto, que dice «fallo» si Uptime Kuma no está sano; y otra al empezar y terminar cada copia y cada verificación. Avisa cuando deja de recibirlas.
- **Las URL de las señales son secretos**: fuera de Git, en un fichero `600`, pasadas a `curl` por su entrada estándar y nunca escritas en un registro.

## Consecuencias

- Una copia robada o un disco retirado no revelan nada sin la clave. **Si la clave se pierde, las copias no se pueden leer**: por eso se guarda en dos sitios.
- La prueba automática no descifra. Que la clave sigue abriendo las copias solo lo demuestra el simulacro: una comprobación de healthchecks.io recuerda hacerlo cada mes.
- La verificación semanal empieza con una copia propia, para no fallar tras un apagón por encontrar la última demasiado antigua. A cambio, ya no detecta que el temporizador nocturno ha dejado de correr: eso lo avisa la comprobación «copia nocturna» de healthchecks.io.
- **Compartir usuario con el despliegue no quita ninguna barrera, porque no la había**: otra cuenta en `docker` sería otro `root`. A cambio, las copias comparten su bloqueo (el entorno no cambia a mitad de copia), su clon y su registro. Quien entre como ese usuario puede borrar las copias del RAID1.
- **Falta la copia fuera de casa.** El RAID1 cubre el fallo de un disco, no un robo, un incendio ni un borrado. La segunda copia, en la UE y con una credencial que no pueda borrar, es M03-T09 y debe estar antes de tener datos reales.
- Uptime Kuma comprueba el camino completo (DNS, proxy, TLS), así que también avisa si falla el proxy. Los certificados de Caddy duran horas: su aviso de caducidad se desactiva.
- La señal a healthchecks.io es la única conexión saliente nueva. Le revela la IP de casa y cuándo corre cada tarea, nada más.
- **El plan gratuito de healthchecks.io** (20 comprobaciones) está planteado para uso no comercial. Con clínicas reales hará falta el de pago o una instancia propia (M13-T05).
- No se copian `.env.staging` (está en el gestor de contraseñas), SeaweedFS (vacío hasta M05), Redis ni Uptime Kuma. No se copian los roles: los crean los scripts de `infra/postgres/init` con las contraseñas de `.env.staging`.
- Las unidades se copian a `/etc/systemd/system` al instalar: un cambio en ellas no llega solo (igual que en el ADR 0023).
- Para producción (M13-T04) esto no basta: `pg_dump` nocturno pierde hasta un día. Allí va pgBackRest con WAL continuo; de aquí se conservan el cifrado en origen, la clave fuera del servidor y la prueba en dos piezas.

## Alternativas descartadas

- **Rol `dentasoft_backup` con `BYPASSRLS` y contraseña**: añade una credencial que guardar y una migración que llegaría a producción, para un usuario que por estar en `docker` ya puede hacer lo mismo sin ella.
- **Usuario propio para las copias**: en el grupo `docker` no aísla nada, y obligaría a compartir el bloqueo y el clon entre dos cuentas.
- **Clave privada en el servidor para restaurar cada semana**: quien entre en el servidor leería todas las copias; el cifrado solo protegería el disco retirado.
- **Cifrado simétrico con contraseña**: la contraseña tendría que estar en el servidor para cifrar.
- **restic o borg**: deduplican y cifran, pero con una contraseña en el servidor que también descifra. Se valorarán para la copia remota (M03-T09).
- **`age` de los repositorios de Ubuntu**: una dependencia más del servidor, con la versión que toque. En una imagen fijada, el PC y el servidor usan la misma.
- **Restaurar sobre el entorno de pruebas**: lo rompe si la copia está mal, que es justo lo que se quiere averiguar.
- **Uptime Kuma en la red `edge`**: vería los servicios por dentro, sin pasar por el proxy, y un fallo de TLS o de DNS no se avisaría.
- **Publicar Uptime Kuma en el proxy**: otra pantalla de inicio de sesión expuesta a la red de casa y a la tailnet.
- **Vigilante externo que consulta el entorno** (UptimeRobot y similares): el entorno no es público.
- **Solo healthchecks.io, sin Uptime Kuma**: sabría que el servidor está encendido, no que Keycloak responde.
- **ntfy o email por Resend como canal principal**: en ntfy.sh el nombre del tema es la única protección, y el email se lee más tarde. Telegram llega al móvil al momento y no depende de nada de casa. Los dos quedan como segundo canal posible, sin código.
