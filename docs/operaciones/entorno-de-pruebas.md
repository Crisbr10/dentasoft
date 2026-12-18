# Entorno de pruebas en el servidor de casa

El entorno de pruebas (M03-T02) corre en el servidor de casa con Docker Compose: [`infra/compose.yml`](../../infra/compose.yml) más [`infra/compose.staging.yml`](../../infra/compose.staging.yml). Las decisiones están en el [ADR 0021](../adr/0021-entorno-de-pruebas-en-el-servidor-de-casa.md).

**Se llega desde la red de casa y, desde fuera, por Tailscale** (M03-T08, [ADR 0022](../adr/0022-acceso-al-entorno-de-pruebas-por-tailscale.md)): ver [«Acceso desde fuera de casa»](#acceso-desde-fuera-de-casa-tailscale). Nada queda abierto a Internet: exponerlo con un dominio es otra tarea (M03-T03), aplazada.

**Se despliega solo con cada fusión en `main`** (M03-T04, [ADR 0023](../adr/0023-despliegue-automatico-por-consulta.md)): ver [«Despliegue automático»](#despliegue-automático). Con él instalado, el clon y `.env.staging` son del usuario `dentasoft-deploy` y están en `/var/lib/dentasoft-deploy/repo`, no en `~/dentasoft`.

## Camino rápido

En el servidor, con el usuario de administración y **sin `sudo`** (los dos scripts lo rechazan). Las URL y las direcciones de los ejemplos son inventadas.

```bash
cd ~/dentasoft/infra        # una copia del repositorio

# 1. Secretos y ajustes: crea .env.staging (modo 600, fuera de Git). No muestra ningún valor.
bash staging/generar-env.sh \
  --url-app https://app.dentasoft.test --url-api https://api.dentasoft.test \
  --url-auth https://auth.dentasoft.test --url-almacenamiento https://s3.dentasoft.test \
  --direccion-red-local 192.168.50.10 --remitente no-reply@dentasoft.test --smtp-host smtp.dentasoft.test --smtp-usuario <usuario>

# 2. Ver qué arrancaría. No cambia nada.
bash staging/desplegar.sh --backend <imagen> --frontend <imagen> --dry-run

# 3. Arrancar. Es el único comando que hace falta para levantar todo desde cero.
bash staging/desplegar.sh --backend <imagen> --frontend <imagen>
```

Después, una sola vez: [guardar los secretos](#secretos), [resolver los nombres](#nombres-y-certificado) e [importar el certificado](#nombres-y-certificado) en cada dispositivo, y [crear el primer administrador](#primer-acceso).

## Qué arranca

| Servicio | Red | Puerto publicado | Memoria |
| --- | --- | --- | --- |
| `proxy` (Caddy) | `edge`, `storage-relay` | `443` en la dirección de la red de casa | 64 MB |
| `storage-relay` (Caddy, descargas de documentos) | `storage-relay`, `storage` | ninguno | 32 MB |
| `frontend` (imagen propia) | `edge` | ninguno | 64 MB |
| `app` (backend, perfiles `prod,staging`) | `edge`, `data`, `storage`, `scan` | ninguno | 768 MB |
| `keycloak` (modo `start`) | `edge`, `data` | `8180` solo en `127.0.0.1` | 1 GB |
| `postgres` | `data` | ninguno | 512 MB |
| `redis` (con contraseña) | `data` | ninguno | 128 MB |
| `seaweedfs` y `seaweedfs-init` | `storage` | ninguno | 512 MB y 128 MB |
| `clamav` (`clamd`, el antivirus) | `scan` | ninguno | 2 GB |
| `freshclam` (firmas del antivirus) | `antivirus-egress` | ninguno | 1,5 GB |

En total, unos 6,7 GB como máximo. `desplegar.sh` compara esa suma con la memoria libre del servidor antes de arrancar.

- **Solo el proxy queda expuesto**, y solo en la dirección de la red de casa: nunca en `0.0.0.0`, así que no responde en la dirección de Tailscale del servidor. Desde fuera se llega a esa misma dirección de casa por una ruta de subred ([«Acceso desde fuera de casa»](#acceso-desde-fuera-de-casa-tailscale)). Docker publica los puertos por delante de `ufw` ([servidor-de-casa.md](servidor-de-casa.md#docker-se-salta-ufw)), por eso ningún otro servicio publica nada fuera de `127.0.0.1`.
- **`data`, `storage` y `storage-relay` son redes internas**: PostgreSQL, Redis y SeaweedFS no tienen salida del servidor ni puerto publicado. A los puertos sin autenticación de SeaweedFS (ADR 0007) solo llegan el backend y `storage-relay`; el proxy nunca.
- **Las descargas de documentos** (M05-T03, [ADR 0034](../adr/0034-descarga-de-documentos-desde-el-navegador.md)) llegan por el cuarto nombre, `DENTASOFT_S3_PUBLIC_ENDPOINT`. El proxy las pasa a `storage-relay`, y este solo deja llegar a SeaweedFS un GET de un documento con la consulta que firma el backend. A todo lo demás (listar el bucket, subir, borrar, una URL sin firma o de más de 5 minutos) responde 404. Ni el proxy ni el relé guardan la firma de una URL en sus registros.
- **El antivirus va en dos contenedores** (ADR 0033): `clamav` solo analiza, en la red interna `scan` que comparte únicamente con el backend, y lee las firmas de un volumen de solo lectura; `freshclam` solo las actualiza, cada 2 horas, y es el único con salida a internet, por su propia red `antivirus-egress`. `clamd` usa unos 950 MiB con las firmas cargadas, y `freshclam` casi lo mismo mientras comprueba una descarga. La primera vez, `desplegar.sh` descarga todas las firmas (unos 200 MB) antes de arrancar nada, con un límite de 60 minutos; `bash desplegar.sh --firmas-antivirus` lo hace por adelantado. `clamav` analiza como mucho cuatro documentos a la vez, con 512 MiB de espacio temporal ([ADR 0033](../adr/0033-subida-segura-de-documentos.md)). Mientras el antivirus no responde, los documentos subidos se quedan en `PENDING_SCAN` y no se sirven.
- **El proxy no registra el nombre de los documentos**: sus registros de errores incluyen las cabeceras de la petición, y el `Caddyfile` quita `X-File-Name`, que lleva el nombre original del fichero. También limita el cuerpo de las peticiones a la API a 20 MiB, el tamaño máximo de un documento.
- **Ningún servicio publica el puerto 9000**, que en este servidor usan Portainer y MinIO.
- **El proxy tiene una dirección fija** en `edge` (`172.31.250.2`). El backend y Keycloak solo se creen las cabeceras `X-Forwarded-*` que llegan de ella. Docker reparte el resto de direcciones de la mitad alta de la subred, para que ningún servicio ocupe la del proxy. Si otra red de Docker ya usa esa subred, cambia juntas `STAGING_EDGE_SUBNET`, `STAGING_EDGE_RANGE` y `STAGING_PROXY_ADDRESS` en `.env.staging`.
- **Reinicio automático**: todos los servicios vuelven a arrancar con el servidor (`restart: unless-stopped`).
- **Memoria de las JVM**: la imagen del backend arranca con `-XX:MaxRAMPercentage=75` (heap de unos 557 MB con su límite), y Keycloak con el 60 % del suyo (`JAVA_OPTS_KC_HEAP`). Comprobado en un arranque real con estos límites: el backend usa unos 350 MB y Keycloak unos 640 MB recién arrancados.

`probar.sh` (job `staging` de la CI) falla si un servicio publica otro puerto, no tiene límite de memoria o política de reinicio, usa una imagen sin fijar o sale de su red.

## Imágenes

- **Backend y frontend**: las publica la CI en GHCR al fusionar en `main`, con la etiqueta del commit ([integracion-continua.md](integracion-continua.md#imagen-del-backend)). Se pasan a `desplegar.sh` con `--backend` y `--frontend`: por ejemplo, `ghcr.io/<propietario>/dentasoft-backend:<sha-del-commit>`. El script rechaza `latest` y cualquier imagen sin la etiqueta de 40 dígitos de un commit o un digest.
  - Desde M03-T04, cada fusión en `main` publica las dos, con una attestation de procedencia. Los commits anteriores solo tienen la imagen de la parte que cambió.
  - Los paquetes de GHCR son públicos, así que el servidor no necesita `docker login`. Si algún día dejan de serlo: un token de solo lectura (`read:packages`) con `docker login ghcr.io` en el servidor, nunca en `.env.staging`.
- **El resto** (PostgreSQL, Keycloak, Redis, SeaweedFS, Caddy): fijadas por etiqueta y digest en [`infra/staging/imagenes.env`](../../infra/staging/imagenes.env), con las mismas versiones que en local.

## Secretos

`generar-env.sh` escribe `infra/.env.staging`:

- Cada secreto sale de `openssl rand -hex`. El script solo muestra **nombres** de variables, nunca valores.
- El fichero se crea con modo `600` y solo donde Git lo ignora. `desplegar.sh` no arranca si otro usuario puede leerlo o si Git lo sigue.
- **Es idempotente**: nunca cambia una variable que ya está en el fichero. Una segunda ejecución solo añade lo que falte.
- La contraseña de SMTP es el único secreto que no es aleatorio: la da el proveedor de correo. Nunca es un argumento: el script la pide sin mostrarla, o lee una línea de la entrada estándar con `--smtp-clave-stdin`.
- **Las claves de los campos cifrados** (`DENTASOFT_CRYPTO_FIELD_KEYS`, `DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY` y `DENTASOFT_CRYPTO_BLIND_INDEX_KEY`, [ADR 0026](../adr/0026-cifrado-de-campos-sensibles.md)) son distintas de una contraseña: **una clave perdida no se puede volver a poner**, porque lo que cifró ya no se lee, ni en la base ni en ninguna copia. El script las añade si faltan las tres, nunca cambia una que ya está y se niega a seguir si el fichero tiene la de los campos y no la del índice ciego, o al revés: esa línea se ha perdido y está en el gestor de contraseñas.
- **La clave maestra de los documentos** (`DENTASOFT_S3_SSE_KEK`, [ADR 0032](../adr/0032-almacenamiento-de-documentos-en-s3.md)) es igual: SeaweedFS cifra con ella cada documento, y **sin ella no se lee ninguno**, ni en el servidor ni en una copia. El script la añade si falta y nunca la cambia. `desplegar.sh` no despliega sin ella ni con un valor que no sean 64 dígitos hexadecimales.
- **La clave de las constancias de destrucción** (`DENTASOFT_ERASURE_RECORD_KEY`, [ADR 0039](../adr/0039-supresion-de-pacientes-al-vencer-la-conservacion.md)) firma cada constancia de destrucción de un paciente, y `reaplicar-destrucciones.sh` rechaza las que no tengan una firma válida con ella. El script la añade si falta y nunca la cambia; `desplegar.sh` no despliega sin ella ni con un valor que no sean 64 dígitos hexadecimales.

**Guárdalos en el gestor de contraseñas** después de generarlos: abre el fichero en el servidor (`less ~/dentasoft/infra/.env.staging`) y copia su contenido a una nota segura. Si se pierde el fichero y el volumen de PostgreSQL sigue ahí, las contraseñas nuevas no coincidirían con las de la base de datos, y los campos cifrados no se podrían leer. Las claves `DENTASOFT_CRYPTO_*`, `DENTASOFT_S3_SSE_KEK` y `DENTASOFT_ERASURE_RECORD_KEY` no van en las copias: restaurar una copia exige sacarlas del gestor ([copias-y-monitorizacion.md](copias-y-monitorizacion.md#las-claves-de-los-campos-cifrados)).

Nunca pegues en un issue, un PR o un chat la salida de `docker compose config` ni la de `docker inspect` de estos contenedores: muestran todos los secretos.

## Nombres y certificado

El proxy sirve cuatro nombres, los de `DENTASOFT_URLS_APP`, `DENTASOFT_URLS_API`, `DENTASOFT_URLS_AUTH` y `DENTASOFT_S3_PUBLIC_ENDPOINT` (las descargas de documentos), con certificados de **la autoridad propia de Caddy** (`tls internal`). Cada dispositivo que use el entorno necesita dos cosas.

**1. Resolver los cuatro nombres a la dirección del servidor.** Mejor en el DNS del router (entradas locales o «DNS estático») que en el fichero `hosts` de cada equipo: vale para todos los dispositivos de la red, también para la tablet, que no tiene fichero `hosts` editable. Elige nombres bajo un dominio que no exista en Internet o que controles.

**2. Confiar en la autoridad de Caddy.** Exporta su certificado raíz (es público, no un secreto):

```bash
docker exec dentasoft-staging-proxy-1 cat /data/caddy/pki/authorities/local/root.crt > caddy-root.crt
```

| Dispositivo | Cómo importarlo |
| --- | --- |
| Windows | Doble clic en el `.crt` → *Instalar certificado* → *Equipo local* → *Entidades de certificación raíz de confianza*. Chrome y Edge lo usan |
| Firefox | *Ajustes* → *Privacidad y seguridad* → *Certificados* → *Ver certificados* → *Autoridades* → *Importar* |
| macOS | Abrirlo con *Acceso a Llaveros* (llavero *Sistema*) y marcarlo como *Confiar siempre* |
| iPad | Enviarlo al iPad, instalar el perfil en *Ajustes* → *Perfil descargado* y activarlo en *General* → *Información* → *Ajustes de confianza de certificados* |
| Android (móvil y tablet de firma) | *Ajustes* → *Seguridad y privacidad* → *Cifrado y credenciales* → *Instalar un certificado* → *Certificado de CA*. Ver [«Android, paso a paso»](#android-paso-a-paso) |

### Android, paso a paso

Vale para el móvil y para la tablet. Los nombres de los menús cambian con el fabricante y la versión: si no los encuentras, busca «certificado» en los ajustes.

1. **Pasa `caddy-root.crt` al dispositivo**: por cable, por correo o desde una carpeta compartida. Es un certificado público, no un secreto.
2. **Pon un bloqueo de pantalla** (PIN, patrón o huella) si no lo tiene: Android lo exige para instalar una autoridad.
3. **Instálalo como autoridad**: *Ajustes* → *Seguridad y privacidad* → *Más ajustes de seguridad* → *Cifrado y credenciales* → *Instalar un certificado* → *Certificado de CA*. Acepta el aviso (*Instalar de todas formas*) y elige el fichero.
   - En Samsung: *Ajustes* → *Seguridad y privacidad* → *Más ajustes de seguridad* → *Instalar desde almacenamiento del dispositivo* → *Certificado de CA*.
   - Desde Android 11, abrir el fichero desde el gestor de archivos no sirve: solo ofrece instalarlo como certificado de VPN y aplicaciones o de wifi, no como autoridad.
4. **Compruébalo**: aparece en *Cifrado y credenciales* → *Credenciales de confianza* → pestaña *Usuario*. Abre la URL de la aplicación (`DENTASOFT_URLS_APP`) en Chrome: carga sin aviso de certificado.

- **Chrome confía en las autoridades instaladas por el usuario.** Firefox para Android no lo hace por defecto: usa Chrome para probar.
- **Las aplicaciones no confían en ellas** salvo que lo declaren. La app de Expo (`mobile/`) tendrá que permitirlo en su build de pruebas.
- Android puede avisar de que la red puede estar supervisada. Es lo esperado con una autoridad propia.
- Para quitarla: *Credenciales de confianza* → *Usuario* → el certificado → *Quitar*.

### Notas

- La autoridad vive en el volumen `caddy-data`. **Si se borra ese volumen, Caddy crea otra** y hay que volver a importar el certificado en todos los dispositivos.
- `Strict-Transport-Security` va con `max-age=300` mientras el certificado sea de esta autoridad (`DENTASOFT_HSTS_MAX_AGE`): un navegador que la recuerde un año dejaría de entrar el día que cambie el certificado. El proxy sustituye la cabecera de un año que envían el backend y Keycloak.
- El puerto 80 no se publica: hay que escribir `https://`.

## Consola de administración de Keycloak

El proxy solo deja pasar `/realms/*` y `/resources/*` de Keycloak. `/admin`, `/health` y `/metrics` responden 404 desde la red. La consola se abre **por un túnel SSH** al puerto que Keycloak publica en `127.0.0.1` del servidor:

```powershell
ssh -L 8180:127.0.0.1:8180 homeserver
# y en el navegador: http://127.0.0.1:8180/admin/
```

- **El puerto local del túnel tiene que ser el mismo** que el del servidor (`STAGING_KEYCLOAK_ADMIN_PORT`, por defecto `8180`) y la dirección, `127.0.0.1`, no `localhost`: Keycloak genera los enlaces de la consola para esa URL exacta (`KC_HOSTNAME_ADMIN`). Si tienes el Keycloak local arrancado en ese puerto, páralo antes.
- **El inicio de sesión de la consola pasa por el nombre público** (`DENTASOFT_URLS_AUTH`), no por el túnel: Keycloak solo sirve por la URL de administración la consola y su API. El equipo desde el que administras necesita, por tanto, los nombres y el certificado del apartado anterior.
- Por eso `/realms/master` es accesible desde la red de casa. El administrador inicial (`KC_BOOTSTRAP_ADMIN_USERNAME`) tiene una contraseña aleatoria de 64 caracteres; aun así, Keycloak lo considera temporal: crea tu propio administrador con OTP en el realm `master` y borra el inicial.

## Acceso desde fuera de casa (Tailscale)

Desde fuera de casa se usan **los mismos nombres, el mismo certificado y las mismas URL**, con Tailscale conectado. El Compose y el proxy no cambian (M03-T08, [ADR 0022](../adr/0022-acceso-al-entorno-de-pruebas-por-tailscale.md)).

- **El servidor hace de *subnet router*** y anuncia dos rutas `/32`: su dirección en la red de casa y la del router. Nunca la red entera.
- **El dominio de los cuatro nombres se resuelve con *split DNS***: Tailscale envía sus consultas al DNS del router.
- **Las reglas de acceso de la tailnet** dejan pasar solo el 443 del servidor y el 53 del router.

En los ejemplos, `192.168.50.10` es el servidor y `192.168.50.1` el router: usa tus direcciones.

### 1. Reglas de acceso, antes que las rutas

Primero las reglas: una ruta aprobada con una política que lo permite todo deja esas direcciones abiertas a toda la tailnet. En el panel de Tailscale, *Access controls*. La política real vive en el panel y **no se copia al repositorio ni a un issue**. Este ejemplo tiene su forma:

```jsonc
{
  "grants": [
    // Los dispositivos de cada usuario, entre sí (SSH y los demás servicios por la dirección de Tailscale)
    { "src": ["autogroup:member"], "dst": ["autogroup:self"], "ip": ["*"] },
    // Uso del exit node
    { "src": ["autogroup:member"], "dst": ["autogroup:internet"], "ip": ["*"] },
    // Entorno de pruebas: solo el 443 del proxy
    { "src": ["autogroup:member"], "dst": ["192.168.50.10/32"], "ip": ["tcp:443"] },
    // DNS del router, para el split DNS
    { "src": ["autogroup:member"], "dst": ["192.168.50.1/32"], "ip": ["tcp:53", "udp:53"] }
  ],
  "tests": [
    {
      "src": "usuario@example.com",
      "proto": "tcp",
      "accept": ["192.168.50.10:443", "192.168.50.1:53"],
      "deny": ["192.168.50.10:22", "192.168.50.10:5050", "192.168.50.1:80", "192.168.50.1:443"]
    },
    { "src": "usuario@example.com", "proto": "udp", "accept": ["192.168.50.1:53"] }
  ]
}
```

- Las pruebas (`tests`) se ejecutan al guardar: si un cambio abriera el 22 del servidor o la administración del router por estas rutas, el panel lo rechaza.
- El *exit node* solo da acceso a direcciones públicas: por él no se llega a la red de casa.
- Si la política ya restringe accesos, se añaden las dos últimas reglas y las pruebas sin quitar lo que había.

### 2. Servidor

Con `sudo`, una sola vez:

```bash
echo 'net.ipv4.ip_forward = 1' | sudo tee /etc/sysctl.d/99-tailscale.conf
sudo sysctl -p /etc/sysctl.d/99-tailscale.conf
sudo tailscale set --advertise-exit-node --advertise-routes=192.168.50.10/32,192.168.50.1/32
tailscale debug prefs | grep -A6 '"AdvertiseRoutes"'
```

- **`--advertise-routes` sustituye la lista entera.** Mira antes qué anuncia el servidor (`tailscale debug prefs`) e incluye lo que quieras conservar. Este servidor es *exit node*: por eso va `--advertise-exit-node` en el mismo comando. El último comando debe mostrar cuatro rutas.
- El reenvío IPv4 ya estaba activo, pero solo porque Docker lo activa al arrancar: el fichero lo deja fijado. El de IPv6 no se toca: no se anuncia ninguna ruta IPv6.
- **`ufw` no necesita ninguna regla.** Su política de reenvío es `DROP`, pero el tráfico reenviado desde `tailscale0` pasa igualmente (comprobado: el DNS del router responde por la tailnet). Si el 53 del router dejara de responder, **no cambies la política general**. Añade solo esta regla, con la interfaz de la red de casa (`ip -o -4 addr show`):

  ```bash
  sudo ufw route allow in on tailscale0 out on <interfaz> to 192.168.50.1 port 53
  ```

### 3. Panel de Tailscale

1. *Machines* → el servidor → *Edit route settings*: aprueba las dos rutas `/32`.
2. *DNS* → *Nameservers* → *Add nameserver* → *Custom*: la dirección del router, con *Restrict to domain* y el dominio de los cuatro nombres (por ejemplo, `home.arpa`).

### 4. Cada dispositivo

Solo los dispositivos que **salen de casa** necesitan las rutas:

- **Tailscale conectado, aceptando subredes y su DNS.** En Windows, Android, iOS y macOS es lo que viene por defecto; en Linux, `sudo tailscale set --accept-routes`.
- **La autoridad de Caddy importada** ([«Nombres y certificado»](#nombres-y-certificado)).

Los que están siempre en casa **no deben aceptar las rutas de subred**, y los que salen deben dejar de usarlas al volver: ver [«En casa, con Tailscale conectado»](#en-casa-con-tailscale-conectado).

### Comprobar

Desde un equipo con Windows de la tailnet:

```powershell
Find-NetRoute -RemoteIPAddress 192.168.50.10 | Select-Object -Last 1   # interfaz Tailscale, prefijo /32
nslookup <nombre-de-la-app> 192.168.50.1                               # responde con la dirección del servidor
curl.exe --ssl-no-revoke -s -o NUL -w "%{http_code}`n" https://<nombre-de-la-app>/   # 200
Test-NetConnection 192.168.50.10 -Port 22                              # TcpTestSucceeded : False
```

- `curl.exe` necesita `--ssl-no-revoke`: la autoridad de Caddy no publica listas de revocación y Windows no puede comprobarla. Los navegadores no lo exigen.
- En el servidor, `tailscale debug netmap` muestra en `PacketFilter` qué destinos y puertos acepta: las dos direcciones deben aparecer solo con el 443 y el 53.
- **Desde fuera** (móvil con datos y el wifi apagado): la aplicación carga y el inicio de sesión funciona; la administración del router y los demás puertos del servidor por su dirección de casa no responden.

### En casa, con Tailscale conectado

Una ruta `/32` gana a la de la red local. Con Tailscale conectado, el equipo llega al servidor y al router **por la tailnet aunque esté en casa**, y solo a los puertos que permiten las reglas de acceso.

- **La aplicación funciona igual.**
- **El SSH al servidor por su dirección de casa no responde.** Entra por su dirección o su nombre de Tailscale. Lo mismo para Portainer, MinIO y pgAdmin.
- **La página de administración del router no se abre.**
- **Si el DNS del equipo es el router, todas sus consultas pasan por el servidor.** Con el servidor apagado, el equipo se queda sin DNS, también para Internet.

Por eso hay una regla para cada tipo de dispositivo:

- **Los que están siempre en casa** (un PC de sobremesa, por ejemplo) **no aceptan las rutas de subred.** Si las aceptan, el router y el DNS pasan por el servidor. En Windows, desmarca *Preferences* → *Use Tailscale subnets*; por línea de comandos, `tailscale set --accept-routes=false`. Tailscale puede seguir conectado: lo demás de la tailnet funciona igual, y el entorno de pruebas se alcanza por la red local.
- **El móvil, y cualquier otro que entre y salga**, al llegar a casa desconecta Tailscale o desactiva sus subredes. Al salir, las vuelve a activar: sin ellas no llega al entorno.

Comprobado en un PC con Windows: con *Use Tailscale subnets* desmarcado, el SSH al servidor por su dirección de casa vuelve a responder.

### Deshacer

```bash
sudo tailscale set --advertise-exit-node --advertise-routes=
```

Deja solo el *exit node*. Quita después el servidor de nombres del dominio en *DNS* y las dos reglas y sus pruebas en *Access controls*. El fichero de `sysctl` puede quedarse: Docker y el *exit node* necesitan el reenvío igualmente.

## Realm

Keycloak arranca con `start --import-realm` y [`infra/keycloak/realm-dentasoft.json`](../../infra/keycloak/realm-dentasoft.json).

> **`--import-realm` solo crea el realm si no existe.** Un cambio posterior en el JSON, o en las variables que se copian al realm en esa primera importación (SMTP, remitente, URL de la app), **no llega a un realm que ya existe**.

En este entorno el realm no se borra: los cambios se hacen en la consola de administración y también en el JSON, para que un entorno nuevo nazca igual ([infra/README.md](../../infra/README.md#cambios-en-el-realm)). Si se usará una herramienta para aplicarlos (`keycloak-config-cli`) se decide en el issue #180.

No se monta `keycloak/local/`: **no hay usuarios de prueba con contraseña conocida**.

## Primer acceso

1. **Administrador de plataforma**. En la consola de Keycloak (por el túnel), realm `dentasoft`: crea tu usuario con el rol `PLATFORM_ADMIN` y con las acciones obligatorias de cambiar la contraseña y configurar el OTP. No lo metas en el grupo `clinic-users` (ADR 0016).
2. **Primera clínica y su administrador**. Entra en la app con ese usuario, crea la clínica e invita a su primer administrador (ADR 0018, V013). La invitación llega por email, con el SMTP configurado en `generar-env.sh`, y pide contraseña y OTP.

Para trabajar dentro de la clínica se usa esa segunda cuenta, no la de plataforma.

## Despliegue automático

Un temporizador de systemd ejecuta cada 5 minutos [`infra/staging/despliegue-automatico.sh`](../../infra/staging/despliegue-automatico.sh) con el usuario `dentasoft-deploy`. El servidor pregunta a GitHub: no hay runner, ni puerto abierto, ni credenciales de GitHub en el servidor. Las decisiones están en el [ADR 0023](../adr/0023-despliegue-automatico-por-consulta.md).

En cada pasada:

1. Trae `main`. Si no ha avanzado, termina sin preguntar nada a la API.
2. Busca el último commit con `ci-ok` en verde. Debe descender del commit desplegado.
3. Descarga las dos imágenes de ese commit y verifica su attestation con `cosign`: firmada por `ci.yml` de este repositorio, en `refs/heads/main` y en ese commit.
4. Deja el clon en ese commit exacto y comprueba que no tiene cambios locales.
5. Ejecuta `desplegar.sh` con las dos imágenes fijadas por el digest verificado: primero `--dry-run` y luego de verdad.

### Instalar

Una sola vez, **después de fusionar M03-T04**: el instalador clona `main`, que debe traer ya el script. Lo ejecutas tú, con `sudo`:

```bash
cd ~/dentasoft && git pull
sudo bash infra/staging/instalar-despliegue.sh --repositorio <propietario>/<repositorio> --dry-run   # enseña cada paso; no cambia nada
sudo bash infra/staging/instalar-despliegue.sh --repositorio <propietario>/<repositorio>
```

- Crea el usuario `dentasoft-deploy`: sin `sudo`, sin contraseña, con shell `nologin` y en el grupo `docker`.
- Clona el repositorio en `/var/lib/dentasoft-deploy/repo` y **mueve allí `.env.staging`** (modo `600`). El de `~/dentasoft/infra` desaparece: desde entonces solo se despliega desde el clon nuevo.
- Anota como desplegado el commit de las imágenes que están en marcha.
- Instala el servicio y el temporizador, y lo deja todo **en pausa**.
- Te añade al grupo `dentasoft-deploy`, para usar `estado`, `pausar` y `reanudar` sin `sudo`. Cierra la sesión y vuelve a entrar para que el grupo se aplique.

Para activarlo:

```bash
bash /var/lib/dentasoft-deploy/repo/infra/staging/despliegue-automatico.sh estado
bash /var/lib/dentasoft-deploy/repo/infra/staging/despliegue-automatico.sh reanudar
```

Los volúmenes no cambian, porque el proyecto de Compose es el mismo. En el primer despliegue los contenedores se recrean una vez: los ficheros que montan están ahora en otra ruta.

### Día a día

```bash
cd /var/lib/dentasoft-deploy/repo/infra/staging
bash despliegue-automatico.sh estado                   # versión desplegada, si está en pausa y últimos despliegues
bash despliegue-automatico.sh pausar "motivo"          # no hace nada hasta reanudar
bash despliegue-automatico.sh reanudar                 # quita la pausa y permite reintentar un commit que falló
sudo -u dentasoft-deploy bash despliegue-automatico.sh comprobar --dry-run   # qué desplegaría; no despliega ni anota nada, y funciona en pausa
journalctl -u dentasoft-deploy.service --since today   # salida de cada pasada
systemctl list-timers dentasoft-deploy.timer           # cuándo es la siguiente
```

El registro está en `/var/lib/dentasoft-deploy/estado/despliegues.log`: una línea por despliegue o rechazo, con la fecha, el commit y el resultado. No contiene secretos: el script no lee `.env.staging`. Se rota solo y guarda cinco ficheros antiguos.

| Resultado | Qué ha pasado | Qué queda en marcha |
| --- | --- | --- |
| `ok` | Se ha desplegado el commit | La versión nueva |
| `rechazado` | Falta una imagen o una attestation, la attestation no es de la CI de `main`, el clon tiene cambios locales o `main` no desciende de lo desplegado | La versión anterior; se reintenta en la siguiente pasada |
| `fallo` | Fallaron las comprobaciones de `desplegar.sh` o el arranque | La versión anterior; ese commit no se reintenta |
| `restaurado` | Tras un arranque fallido, la versión anterior vuelve a estar en marcha | La versión anterior |
| `pausado` | Tampoco arrancó la versión anterior, no se pudo fijar por digest, o el clon no quedó como estaba | Lo que haya: hay que mirarlo a mano |

- **Un commit que falla no se reintenta** hasta que `main` avance o hasta `reanudar`.
- **Volver a la versión anterior no deshace una migración de Flyway** que la versión nueva ya aplicó.
- **La versión anterior se arranca fijada por digest**: el que el script verificó al desplegarla o, si se arrancó a mano desde una etiqueta, el de la imagen local que estaba en marcha. Nunca se vuelve a preguntar al registro qué es una etiqueta.
- **Pausar durante un despliegue no impide volver atrás** si el arranque falla: la pausa solo detiene las pasadas siguientes.
- **Un cambio en las unidades de systemd no llega solo**: hay que volver a ejecutar el instalador.
- **El usuario `dentasoft-deploy` está en el grupo `docker`, que equivale a `root`.** Que no tenga `sudo` separa ficheros y limita accidentes; no es una barrera de seguridad.

### Cuando un commit necesita una variable nueva

El despliegue automático no toca `.env.staging`. Si un commit añade una variable obligatoria, las comprobaciones de `desplegar.sh` fallan, el resultado es `fallo` y sigue en marcha la versión anterior. Para añadirla:

```bash
cd /var/lib/dentasoft-deploy/repo/infra/staging
bash despliegue-automatico.sh pausar "variable nueva"
sudo -u dentasoft-deploy git switch --detach <commit-nuevo>
sudo -u dentasoft-deploy bash generar-env.sh               # añade lo que falta; no muestra ningún valor
sudo -u dentasoft-deploy git switch --detach <commit-desplegado>
bash despliegue-automatico.sh reanudar                     # el automático reintenta el commit nuevo
```

Es mejor no llegar al `fallo`: con la variable añadida **antes de fusionar**, el primer despliegue ya la encuentra. Se hace igual, con el último commit de la rama del PR en lugar del commit nuevo de `main`. El caso de M04-T01 está a continuación.

### Antes de fusionar M04-T01: las claves de los campos cifrados

M04-T01 añade tres variables obligatorias, las claves de los campos cifrados ([ADR 0026](../adr/0026-cifrado-de-campos-sensibles.md)), y la migración `V016`. Sin las claves, `desplegar.sh` falla en sus comprobaciones y el commit queda en `fallo`. Hazlo con el PR aprobado y justo antes de fusionarlo, en el servidor, con tu usuario (del grupo `dentasoft-deploy`):

```bash
cd /var/lib/dentasoft-deploy/repo/infra/staging
bash despliegue-automatico.sh estado                     # anota el commit desplegado
bash despliegue-automatico.sh pausar "claves de M04-T01"

# El generar-env.sh de la rama, que es el que conoce las claves.
sudo -u dentasoft-deploy git fetch --no-tags origin feature/31-M04-T01-modelo-pacientes-cifrado
sudo -u dentasoft-deploy git switch --detach FETCH_HEAD
sudo -u dentasoft-deploy bash generar-env.sh --dry-run   # debe decir: would add las tres DENTASOFT_CRYPTO_* y
                                                         # «3 variable(s) would be added»; nada más
sudo -u dentasoft-deploy bash generar-env.sh             # las añade; no muestra ningún valor

# Al gestor de contraseñas, ahora: no están en ninguna copia. less usa su propia pantalla, y al salir (q)
# las claves no quedan en el historial de la terminal.
sudo -u dentasoft-deploy grep '^DENTASOFT_CRYPTO_' ../.env.staging | less

# El clon, como estaba: el automático rechaza un clon con cambios o en otro commit.
sudo -u dentasoft-deploy git switch --detach <commit-desplegado>
sudo -u dentasoft-deploy git status --porcelain          # no debe mostrar nada
bash despliegue-automatico.sh reanudar
```

- **Si el `--dry-run` dice otra cosa, para.** Si dice que falta solo una de las claves, se niega a seguir: esa línea se perdió y hay que restaurarla del gestor de contraseñas, nunca generar otra. Si dice que no añadiría ninguna, ya estaban: comprueba que están en el gestor.
- Las variables de más no molestan a la versión en marcha: su Compose no las usa.
- Copia en el gestor de contraseñas **las tres líneas**, en la misma nota que el resto de `.env.staging`.
- Fusiona el PR. Cuando la CI de `main` termine, el automático lo despliega en su siguiente pasada. Comprueba:

  ```bash
  bash despliegue-automatico.sh estado                   # ok, en el commit de la fusión
  docker compose -p dentasoft-staging ps                 # todo healthy
  ```

- El primer simulacro de restauración después de esto ya pide `--claves-cifrado` ([copias-y-monitorizacion.md](copias-y-monitorizacion.md#simulacro)).

### Si el despliegue de M04-T01 falla

Mira primero por qué: `bash despliegue-automatico.sh estado` y `journalctl -u dentasoft-deploy.service --since today`. **Un commit en `fallo` no se reintenta** hasta que `main` avance o hasta `reanudar`.

- **`fallo` en las comprobaciones** (lo normal si faltan las claves): no se ha arrancado nada nuevo y `V016` no se ha aplicado. Haz los pasos de [«Cuando un commit necesita una variable nueva»](#cuando-un-commit-necesita-una-variable-nueva) con el commit de la fusión (ya está en el clon: sin `git fetch` de la rama), guarda las claves en el gestor y termina con `reanudar`, que reintenta ese mismo commit.
- **`restaurado`** (la versión nueva no arrancó y la anterior vuelve a estar en marcha): si Flyway llegó a aplicar `V016`, **se queda aplicada**. La versión anterior arranca igual, porque Flyway ignora las migraciones que no conoce, y no usa las tablas nuevas, que están vacías. Corrige la causa:
  - si es del entorno (una variable, la memoria, el disco), arréglala y ejecuta `reanudar`;
  - si es del código, el arreglo va en un PR nuevo, y el automático lo despliega cuando `main` avance. **Nunca se edita `V016`** una vez fusionada: un cambio de esquema va en otra migración.
- **`pausado`**: tampoco arrancó la versión anterior. Se mira a mano, como cualquier `pausado` (tabla de resultados de arriba).
- **No borres una clave para que se genere otra.** Mientras no haya pacientes no se pierde nada, pero en cuanto los haya, lo cifrado con la clave borrada no se vuelve a leer. Si una clave está mal, recupérala del gestor.
- Deshacer `V016` a mano (su cabecera dice cómo) solo tiene sentido si hay que volver atrás del todo, y nunca con datos reales.

### Antes de fusionar M05-T01: la clave maestra de los documentos

M05-T01 añade una variable obligatoria, `DENTASOFT_S3_SSE_KEK`, la clave maestra con la que SeaweedFS cifra los documentos ([ADR 0032](../adr/0032-almacenamiento-de-documentos-en-s3.md)). Sin ella, `desplegar.sh` falla en sus comprobaciones, Compose no arranca SeaweedFS y el commit queda en `fallo`. El backend, además, ya lee las variables `DENTASOFT_S3_*`. Se hace como con M04-T01: con el PR aprobado y justo antes de fusionarlo, en el servidor, con tu usuario (del grupo `dentasoft-deploy`):

```bash
cd /var/lib/dentasoft-deploy/repo/infra/staging
bash despliegue-automatico.sh estado                     # anota el commit desplegado
bash despliegue-automatico.sh pausar "clave de M05-T01"

# El generar-env.sh de la rama, que es el que conoce la clave.
sudo -u dentasoft-deploy git fetch --no-tags origin feature/37-M05-T01-almacenamiento-s3
sudo -u dentasoft-deploy git switch --detach FETCH_HEAD
sudo -u dentasoft-deploy bash generar-env.sh --dry-run   # debe decir: would add  DENTASOFT_S3_SSE_KEK y
                                                         # «1 variable(s) would be added»; nada más
sudo -u dentasoft-deploy bash generar-env.sh             # la añade; no muestra ningún valor

# Al gestor de contraseñas, ahora: no está en ninguna copia. less usa su propia pantalla, y al salir (q)
# la clave no queda en el historial de la terminal.
sudo -u dentasoft-deploy grep '^DENTASOFT_S3_SSE_KEK=' ../.env.staging | less

# El clon, como estaba: el automático rechaza un clon con cambios o en otro commit.
sudo -u dentasoft-deploy git switch --detach <commit-desplegado>
sudo -u dentasoft-deploy git status --porcelain          # no debe mostrar nada
bash despliegue-automatico.sh reanudar
```

- **Si el `--dry-run` dice otra cosa, para.** Si dice que no añadiría ninguna, ya estaba: comprueba que está en el gestor.
- Hoy SeaweedFS no guarda ningún documento, así que añadir la clave no cambia nada de lo guardado. **A partir de M05-T02, nunca la borres para que se genere otra**: los documentos cifrados con la anterior no se volverían a leer.
- La variable de más no molesta a la versión en marcha: su Compose no la usa.
- Copia la línea en el gestor de contraseñas, en la misma nota que el resto de `.env.staging`.
- Fusiona el PR y, cuando el automático lo despliegue, comprueba `bash despliegue-automatico.sh estado` (ok, en el commit de la fusión) y `docker compose -p dentasoft-staging ps` (todo healthy).
- Si el despliegue falla en las comprobaciones, haz los pasos de [«Cuando un commit necesita una variable nueva»](#cuando-un-commit-necesita-una-variable-nueva) con el commit de la fusión, guarda la clave en el gestor y termina con `reanudar`. Esta tarea no tiene migraciones.

### Antes de fusionar M05-T02: las firmas del antivirus

M05-T02 añade el antivirus (`clamav` y `freshclam`, [ADR 0033](../adr/0033-subida-segura-de-documentos.md)) y no añade variables. La primera vez hay que descargar todas sus firmas, unos 200 MB. `desplegar.sh` lo hace antes de arrancar nada, pero si en ese momento los servidores de ClamAV van lentos o piden esperar, el despliegue automático se queda en `fallo` y no lo reintenta. Para que no dependa de eso, descárgalas antes de fusionar, en el servidor, con tu usuario (del grupo `dentasoft-deploy`):

```bash
cd /var/lib/dentasoft-deploy/repo/infra/staging
bash despliegue-automatico.sh estado                     # anota el commit desplegado
bash despliegue-automatico.sh pausar "firmas de M05-T02"

# El desplegar.sh de la rama, que es el que conoce el antivirus.
sudo -u dentasoft-deploy git fetch --no-tags origin feature/38-M05-T02-subida-segura
sudo -u dentasoft-deploy git switch --detach FETCH_HEAD
sudo -u dentasoft-deploy bash desplegar.sh --firmas-antivirus   # unos minutos; termina con «Only the antivirus
                                                                 # signatures: nothing else was started or changed.»

# El clon, como estaba: el automático rechaza un clon con cambios o en otro commit.
sudo -u dentasoft-deploy git switch --detach <commit-desplegado>
sudo -u dentasoft-deploy git status --porcelain          # no debe mostrar nada
bash despliegue-automatico.sh reanudar
```

- Solo crea el volumen de las firmas y la red de salida de `freshclam`, y arranca `freshclam` una vez. La versión en marcha sigue igual.
- Si tarda más de 60 minutos o falla, dice por qué y no arranca nada. Una descarga cortada no cuenta como completa: comprueba que estén las tres bases de firmas (`main`, `daily` y `bytecode`). Vuelve a ejecutarlo más tarde: con las firmas ya en el volumen, termina enseguida. Con `--dry-run` dice qué haría, sin descargar nada.
- Fusiona el PR y, cuando el automático lo despliegue, comprueba `bash despliegue-automatico.sh estado` (ok, en el commit de la fusión) y `docker compose -p dentasoft-staging ps` (todo healthy, `clamav` y `freshclam` incluidos).
- Si aun así el despliegue queda en `fallo` por las firmas, no ha arrancado nada nuevo: ejecuta `sudo -u dentasoft-deploy bash desplegar.sh --firmas-antivirus` con el commit de la fusión y termina con `bash despliegue-automatico.sh reanudar`, que reintenta ese mismo commit. Esta tarea no tiene migraciones de datos que deshacer: `V025` solo crea tablas nuevas.

### Antes de fusionar M05-T03: el nombre de las descargas

M05-T03 añade una variable obligatoria, `DENTASOFT_S3_PUBLIC_ENDPOINT`: la URL pública desde la que los navegadores descargan los documentos, con un nombre propio ([ADR 0034](../adr/0034-descarga-de-documentos-desde-el-navegador.md)). Sin ella, `desplegar.sh` falla en sus comprobaciones y el commit queda en `fallo`. Antes de fusionar:

1. **En el DNS del router**, una entrada más con la dirección del servidor, en el mismo dominio que los otros tres nombres (por ejemplo, `s3.home.arpa`). Con Tailscale no hace falta nada más: el *split DNS* ya envía ese dominio al router.
2. **En el servidor**, con tu usuario (del grupo `dentasoft-deploy`):

```bash
cd /var/lib/dentasoft-deploy/repo/infra/staging
bash despliegue-automatico.sh estado                     # anota el commit desplegado
bash despliegue-automatico.sh pausar "nombre de M05-T03"

# El generar-env.sh de la rama, que es el que conoce la variable.
sudo -u dentasoft-deploy git fetch --no-tags origin feature/39-M05-T03-descarga-url-firmada
sudo -u dentasoft-deploy git switch --detach FETCH_HEAD
sudo -u dentasoft-deploy bash generar-env.sh --url-almacenamiento https://<nombre-de-las-descargas> --dry-run
                                                         # debe decir: would add  DENTASOFT_S3_PUBLIC_ENDPOINT y
                                                         # «1 variable(s) would be added»; nada más
sudo -u dentasoft-deploy bash generar-env.sh --url-almacenamiento https://<nombre-de-las-descargas>

# El clon, como estaba: el automático rechaza un clon con cambios o en otro commit.
sudo -u dentasoft-deploy git switch --detach <commit-desplegado>
sudo -u dentasoft-deploy git status --porcelain          # no debe mostrar nada
bash despliegue-automatico.sh reanudar
```

- El nombre tiene que ser distinto de los otros tres: `generar-env.sh` lo rechaza si coincide con alguno.
- La variable de más no molesta a la versión en marcha: su Compose no la usa.
- El certificado del nombre nuevo lo emite la misma autoridad de Caddy: los dispositivos que ya la tienen importada no necesitan nada más.
- Fusiona el PR y, cuando el automático lo despliegue, comprueba `bash despliegue-automatico.sh estado` (ok, en el commit de la fusión) y `docker compose -p dentasoft-staging ps` (todo healthy, `storage-relay` incluido). `bash desplegar.sh --dry-run` avisa si el nombre nuevo no resuelve a la dirección del servidor.
- Esta tarea no tiene migraciones.

### Antes de fusionar M04-T08: la clave de las constancias de destrucción

M04-T08 añade una variable obligatoria, `DENTASOFT_ERASURE_RECORD_KEY`, la clave HMAC con la que el backend firma cada constancia de destrucción de un paciente ([ADR 0039](../adr/0039-supresion-de-pacientes-al-vencer-la-conservacion.md)). Sin ella, `desplegar.sh` falla en sus comprobaciones y el backend no arranca. Se añade como la de M05-T01 (mismos pasos, con la rama `feature/215-M04-T08-supresion-pacientes`): el `--dry-run` debe decir `would add  DENTASOFT_ERASURE_RECORD_KEY` y «1 variable(s) would be added», y la línea va al gestor de contraseñas, porque no está en ninguna copia.

- **Nunca la borres para que se genere otra**: `reaplicar-destrucciones.sh` rechaza las constancias firmadas con la anterior, y esas destrucciones no se podrían reaplicar tras una restauración.
- Esta tarea trae la migración `V030`, que se aplica sola al arrancar.

### Desplegar a mano

Con el despliegue automático instalado, un despliegue a mano se hace con su usuario y con el automático en pausa. Los dos comparten un bloqueo: nunca corren dos a la vez.

```bash
cd /var/lib/dentasoft-deploy/repo/infra/staging
bash despliegue-automatico.sh pausar "despliegue a mano"
sudo -u dentasoft-deploy bash desplegar.sh --backend <imagen> --frontend <imagen> --dry-run
sudo -u dentasoft-deploy bash desplegar.sh --backend <imagen> --frontend <imagen>
bash despliegue-automatico.sh reanudar
```

Al reanudar, el automático despliega el último commit en verde de `main` que sea posterior al que tiene anotado.

## Actualizar

Sin el despliegue automático instalado:

```bash
git pull
bash staging/generar-env.sh                                              # añade variables nuevas, si las hay
bash staging/desplegar.sh --backend <imagen> --frontend <imagen> --dry-run
bash staging/desplegar.sh --backend <imagen> --frontend <imagen>
```

Sin `--backend` o `--frontend`, `desplegar.sh` mantiene la imagen que ya está en marcha.

## Qué comprueba `desplegar.sh`

Antes de arrancar, y lo único que hace con `--dry-run`:

- No se ejecuta como `root`; Docker y Compose responden.
- `.env.staging` existe, tiene modo `600`, Git no lo sigue, no le falta ninguna variable y no fija ninguna variable `COMPOSE_`.
- Las imágenes están fijadas por commit o digest.
- La dirección del proxy es privada y es de este servidor; nunca `0.0.0.0`.
- Los puertos 443 y el de la consola están libres. **Si los ocupa un contenedor que no es del entorno, lo nombra y se detiene**: pararlo es decisión tuya (`docker stop <nombre>`). El script nunca para ni borra un contenedor que no ha creado.
- La subred del proxy no la usa otra red de Docker.
- La configuración solo publica el proxy y la consola en `127.0.0.1`, y los límites de memoria caben en la memoria libre.
- Avisa, sin detenerse, de los contenedores de otros proyectos publicados en todas las interfaces (issue #181) y de los nombres que el servidor no resuelve.

Antes de arrancar, y ya sin `--dry-run`, descarga las firmas del antivirus si aún no están (la primera vez, hasta 60 minutos). Si no puede, se detiene sin arrancar nada nuevo.

Después de arrancar comprueba que todos los servicios están sanos y qué puertos han quedado publicados de verdad.

## Copias y monitorización

Copia cifrada cada noche a otro disco, prueba de restauración semanal, Uptime Kuma y avisos externos (M03-T06): ver [copias-y-monitorizacion.md](copias-y-monitorizacion.md).

## Lo que no se hace

- **Nunca `docker compose down -v`** ni borrar volúmenes: se pierden la base de datos, el realm con sus usuarios y OTP, los ficheros y la autoridad de certificados. Para parar el entorno sin perder nada: `docker compose -p dentasoft-staging stop`.
- No se cambia una contraseña editando `.env.staging`: PostgreSQL y Keycloak guardan las suyas en sus volúmenes desde el primer arranque.
- No se usan datos reales de pacientes, tampoco aquí.

## Pruebas

```bash
bash infra/staging/probar.sh               # scripts del entorno y configuración de Compose
bash infra/staging/probar-despliegue.sh    # despliegue automático, con GitHub, el registro y cosign simulados
bash infra/staging/probar-instalacion.sh   # instalador del despliegue automático, en un contenedor con systemd
bash infra/staging/probar-copias.sh        # copias, restauración, Uptime Kuma y latido (ver copias-y-monitorizacion.md)
bash infra/staging/probar-instalacion-copias.sh   # instalador y unidades de las copias
```

`probar.sh` ejecuta los scripts de verdad en un contenedor Ubuntu 24.04 desechable y revisa la configuración de Compose. No arranca el entorno: `desplegar.sh` solo corre con `--dry-run` o se detiene en sus comprobaciones. Necesita Docker. En un equipo con el puerto 443 ocupado se salta el caso del contenedor ajeno en ese puerto; la CI lo ejecuta siempre.
