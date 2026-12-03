# Entorno de pruebas en el servidor de casa

El entorno de pruebas (M03-T02) corre en el servidor de casa con Docker Compose: [`infra/compose.yml`](../../infra/compose.yml) más [`infra/compose.staging.yml`](../../infra/compose.staging.yml). Las decisiones están en el [ADR 0021](../adr/0021-entorno-de-pruebas-en-el-servidor-de-casa.md).

De momento **solo se llega desde la red de casa**. Nada queda abierto a Internet: exponerlo con un dominio es otra tarea (M03-T03).

## Camino rápido

En el servidor, con el usuario de administración y **sin `sudo`** (los dos scripts lo rechazan). Las URL y las direcciones de los ejemplos son inventadas.

```bash
cd ~/dentasoft/infra        # una copia del repositorio

# 1. Secretos y ajustes: crea .env.staging (modo 600, fuera de Git). No muestra ningún valor.
bash staging/generar-env.sh \
  --url-app https://app.dentasoft.test --url-api https://api.dentasoft.test \
  --url-auth https://auth.dentasoft.test --direccion-red-local 192.168.50.10 \
  --remitente no-reply@dentasoft.test --smtp-host smtp.dentasoft.test --smtp-usuario <usuario>

# 2. Ver qué arrancaría. No cambia nada.
bash staging/desplegar.sh --backend <imagen> --frontend <imagen> --dry-run

# 3. Arrancar. Es el único comando que hace falta para levantar todo desde cero.
bash staging/desplegar.sh --backend <imagen> --frontend <imagen>
```

Después, una sola vez: [guardar los secretos](#secretos), [resolver los nombres](#nombres-y-certificado) e [importar el certificado](#nombres-y-certificado) en cada dispositivo, y [crear el primer administrador](#primer-acceso).

## Qué arranca

| Servicio | Red | Puerto publicado | Memoria |
| --- | --- | --- | --- |
| `proxy` (Caddy) | `edge` | `443` en la dirección de la red de casa | 64 MB |
| `frontend` (imagen propia) | `edge` | ninguno | 64 MB |
| `app` (backend, perfiles `prod,staging`) | `edge`, `data`, `storage` | ninguno | 768 MB |
| `keycloak` (modo `start`) | `edge`, `data` | `8180` solo en `127.0.0.1` | 1 GB |
| `postgres` | `data` | ninguno | 512 MB |
| `redis` (con contraseña) | `data` | ninguno | 128 MB |
| `seaweedfs` y `seaweedfs-init` | `storage` | ninguno | 512 MB y 128 MB |

En total, unos 3,2 GB como máximo. `desplegar.sh` compara esa suma con la memoria libre del servidor antes de arrancar.

- **Solo el proxy queda expuesto**, y solo en la dirección de la red de casa: nunca en `0.0.0.0`, así que tampoco por Tailscale. Docker publica los puertos por delante de `ufw` ([servidor-de-casa.md](servidor-de-casa.md#docker-se-salta-ufw)), por eso ningún otro servicio publica nada fuera de `127.0.0.1`.
- **`data` y `storage` son redes internas**: PostgreSQL, Redis y SeaweedFS no tienen salida del servidor ni puerto publicado. Los puertos sin autenticación de SeaweedFS (ADR 0007) solo los alcanza el backend.
- **Ningún servicio publica el puerto 9000**, que en este servidor usan Portainer y MinIO.
- **El proxy tiene una dirección fija** en `edge` (`172.31.250.2`). El backend y Keycloak solo se creen las cabeceras `X-Forwarded-*` que llegan de ella. Docker reparte el resto de direcciones de la mitad alta de la subred, para que ningún servicio ocupe la del proxy. Si otra red de Docker ya usa esa subred, cambia juntas `STAGING_EDGE_SUBNET`, `STAGING_EDGE_RANGE` y `STAGING_PROXY_ADDRESS` en `.env.staging`.
- **Reinicio automático**: todos los servicios vuelven a arrancar con el servidor (`restart: unless-stopped`).
- **Memoria de las JVM**: la imagen del backend arranca con `-XX:MaxRAMPercentage=75` (heap de unos 557 MB con su límite), y Keycloak con el 60 % del suyo (`JAVA_OPTS_KC_HEAP`). Comprobado en un arranque real con estos límites: el backend usa unos 350 MB y Keycloak unos 640 MB recién arrancados.

`probar.sh` (job `staging` de la CI) falla si un servicio publica otro puerto, no tiene límite de memoria o política de reinicio, usa una imagen sin fijar o sale de su red.

## Imágenes

- **Backend y frontend**: las publica la CI en GHCR al fusionar en `main`, con la etiqueta del commit ([integracion-continua.md](integracion-continua.md#imagen-del-backend)). Se pasan a `desplegar.sh` con `--backend` y `--frontend`: por ejemplo, `ghcr.io/<propietario>/dentasoft-backend:<sha-del-commit>`. El script rechaza `latest` y cualquier imagen sin la etiqueta de 40 dígitos de un commit o un digest.
  - Cada imagen se publica solo cuando cambia su parte del repositorio: usa, de cada una, la del último commit de `main` que la publicó.
  - Los paquetes de GHCR son públicos, así que el servidor no necesita `docker login`. Si algún día dejan de serlo: un token de solo lectura (`read:packages`) con `docker login ghcr.io` en el servidor, nunca en `.env.staging`.
- **El resto** (PostgreSQL, Keycloak, Redis, SeaweedFS, Caddy): fijadas por etiqueta y digest en [`infra/staging/imagenes.env`](../../infra/staging/imagenes.env), con las mismas versiones que en local.

## Secretos

`generar-env.sh` escribe `infra/.env.staging`:

- Cada secreto sale de `openssl rand -hex`. El script solo muestra **nombres** de variables, nunca valores.
- El fichero se crea con modo `600` y solo donde Git lo ignora. `desplegar.sh` no arranca si otro usuario puede leerlo o si Git lo sigue.
- **Es idempotente**: nunca cambia una variable que ya está en el fichero. Una segunda ejecución solo añade lo que falte.
- La contraseña de SMTP es el único secreto que no es aleatorio: la da el proveedor de correo. Nunca es un argumento: el script la pide sin mostrarla, o lee una línea de la entrada estándar con `--smtp-clave-stdin`.

**Guárdalos en el gestor de contraseñas** después de generarlos: abre el fichero en el servidor (`less ~/dentasoft/infra/.env.staging`) y copia su contenido a una nota segura. Si se pierde el fichero y el volumen de PostgreSQL sigue ahí, las contraseñas nuevas no coincidirían con las de la base de datos.

Nunca pegues en un issue, un PR o un chat la salida de `docker compose config` ni la de `docker inspect` de estos contenedores: muestran todos los secretos.

## Nombres y certificado

El proxy sirve tres nombres, los de `DENTASOFT_URLS_APP`, `DENTASOFT_URLS_API` y `DENTASOFT_URLS_AUTH`, con certificados de **la autoridad propia de Caddy** (`tls internal`). Cada dispositivo que use el entorno necesita dos cosas.

**1. Resolver los tres nombres a la dirección del servidor.** Mejor en el DNS del router (entradas locales o «DNS estático») que en el fichero `hosts` de cada equipo: vale para todos los dispositivos de la red, también para la tablet, que no tiene fichero `hosts` editable. Elige nombres bajo un dominio que no exista en Internet o que controles.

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
| Tablet de firma (Android) | *Ajustes* → *Seguridad* → *Cifrado y credenciales* → *Instalar un certificado* → *Certificado de CA*. Las apps de Android solo confían en autoridades instaladas por el usuario si lo declaran: la app de Expo (`mobile/`) tendrá que permitirlo en su build de pruebas |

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

## Realm

Keycloak arranca con `start --import-realm` y [`infra/keycloak/realm-dentasoft.json`](../../infra/keycloak/realm-dentasoft.json).

> **`--import-realm` solo crea el realm si no existe.** Un cambio posterior en el JSON, o en las variables que se copian al realm en esa primera importación (SMTP, remitente, URL de la app), **no llega a un realm que ya existe**.

En este entorno el realm no se borra: los cambios se hacen en la consola de administración y también en el JSON, para que un entorno nuevo nazca igual ([infra/README.md](../../infra/README.md#cambios-en-el-realm)). Si se usará una herramienta para aplicarlos (`keycloak-config-cli`) se decide en el issue #180.

No se monta `keycloak/local/`: **no hay usuarios de prueba con contraseña conocida**.

## Primer acceso

1. **Administrador de plataforma**. En la consola de Keycloak (por el túnel), realm `dentasoft`: crea tu usuario con el rol `PLATFORM_ADMIN` y con las acciones obligatorias de cambiar la contraseña y configurar el OTP. No lo metas en el grupo `clinic-users` (ADR 0016).
2. **Primera clínica y su administrador**. Entra en la app con ese usuario, crea la clínica e invita a su primer administrador (ADR 0018, V013). La invitación llega por email, con el SMTP configurado en `generar-env.sh`, y pide contraseña y OTP.

Para trabajar dentro de la clínica se usa esa segunda cuenta, no la de plataforma.

## Actualizar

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

Después de arrancar comprueba que todos los servicios están sanos y qué puertos han quedado publicados de verdad.

## Lo que no se hace

- **Nunca `docker compose down -v`** ni borrar volúmenes: se pierden la base de datos, el realm con sus usuarios y OTP, los ficheros y la autoridad de certificados. Para parar el entorno sin perder nada: `docker compose -p dentasoft-staging stop`.
- No se cambia una contraseña editando `.env.staging`: PostgreSQL y Keycloak guardan las suyas en sus volúmenes desde el primer arranque.
- No se usan datos reales de pacientes, tampoco aquí.

## Pruebas

```bash
bash infra/staging/probar.sh
```

Ejecuta los scripts de verdad en un contenedor Ubuntu 24.04 desechable y revisa la configuración de Compose. No arranca el entorno: `desplegar.sh` solo corre con `--dry-run`. Necesita Docker. En un equipo con el puerto 443 ocupado se salta el caso del contenedor ajeno en ese puerto; la CI lo ejecuta siempre.
