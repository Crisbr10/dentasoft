# 0021 — Entorno de pruebas en el servidor de casa: proxy propio, redes internas y sin `keycloak-config-cli`

Fecha: 2026-12-02 · Estado: aceptada

## Contexto

El entorno de pruebas (M03-T02) corre en el servidor de casa, junto a contenedores que ya estaban allí (Portainer, MinIO, pgAdmin). Dos hechos condicionan el diseño:

- **Docker publica los puertos por delante de `ufw`** (M03-T01): un puerto publicado en todas las interfaces queda abierto a la red de casa y a Tailscale, diga lo que diga el cortafuegos.
- **De momento solo se usa desde la red de casa.** Exponerlo a Internet con un dominio es otra decisión (M03-T03).

Había que decidir qué queda expuesto y con qué proxy, dónde se guardan los ficheros, cómo se sirve el frontend sin fijar un dominio (ADR 0006) y cómo se aplican los cambios del realm de Keycloak.

## Decisión

- **Un proxy propio, Caddy, dentro del Compose**, es el único servicio expuesto: publica el 443 en la dirección de la red de casa, nunca en `0.0.0.0`. Emite los certificados con su propia autoridad (`tls internal`), que se importa en cada dispositivo. Reparte por nombre al frontend, a la API y a Keycloak.
- **Tres redes**. `edge` (proxy, frontend, backend, Keycloak) y dos internas, sin salida del servidor: `data` (PostgreSQL y Redis) y `storage` (SeaweedFS). Ningún servicio de datos publica un puerto.
- **El proxy tiene una dirección fija** en `edge`, fuera del rango que Docker reparte. El backend (`DENTASOFT_TRUSTED_PROXIES`) y Keycloak (`KC_PROXY_TRUSTED_ADDRESSES`) solo se creen las cabeceras de reenvío de esa dirección.
- **Keycloak en modo `start`**, con el nombre público por variable (`KC_HOSTNAME`). El proxy solo deja pasar `/realms/*` y `/resources/*`. La consola de administración se abre por un túnel SSH a un puerto publicado solo en `127.0.0.1` (`KC_HOSTNAME_ADMIN`).
- **SeaweedFS en el propio Compose**, como en local, y no un proveedor externo. El criterio de la tarea lo admite si ningún puerto sin autenticación sale de su red: en `storage` solo están SeaweedFS y el backend.
- **El frontend es una imagen propia**, servida por Caddy, que lee sus URL al arrancar: `config.json` y la `Content-Security-Policy` se generan desde variables del contenedor. La misma imagen vale para cualquier dominio (ADR 0006).
- **El backend arranca con `prod,staging`**. El perfil `staging` solo lleva lo que cambie respecto a producción; hoy, nada. `StagingProfileTests` comprueba que la documentación de la API sigue apagada y el OTP sigue siendo obligatorio.
- **Imágenes fijadas**: las nuestras, por la etiqueta del commit; las de terceros, por etiqueta y digest en `infra/staging/imagenes.env`.
- **Secretos generados por un script** (`generar-env.sh`), con `openssl rand`, en un fichero con modo `600` fuera de Git. Ningún script muestra un valor.
- **Sin `keycloak-config-cli`**. El realm se crea con `--import-realm` en el primer arranque; los cambios posteriores se hacen en la consola y en el JSON. Evaluar la herramienta queda en el issue #180.

## Consecuencias

- Lo único que alcanza la red de casa es el 443 del proxy. `infra/staging/probar.sh` lo comprueba en la CI sobre la configuración de Compose, junto con los límites de memoria, las redes y las imágenes fijadas.
- Cada dispositivo necesita resolver tres nombres (en el DNS del router) y confiar en la autoridad de Caddy. La tablet de firma, también. Si se borra el volumen de Caddy, hay que repetirlo en todos.
- `Strict-Transport-Security` va con una duración corta mientras el certificado sea de esa autoridad. El proxy sustituye la cabecera de un año del backend y de Keycloak.
- El inicio de sesión de la consola de Keycloak pasa por el nombre público, así que `/realms/master` es accesible desde la red de casa. Lo protegen la contraseña aleatoria del administrador inicial y el paso documentado de sustituirlo por uno propio con OTP.
- Un cambio en `realm-dentasoft.json` no llega solo al realm de pruebas: hay que repetirlo a mano. Es el coste de no usar `keycloak-config-cli`.
- Los ficheros de pruebas comparten disco y servidor con la base de datos: no hay copia fuera hasta M03-T06.
- Hay dos Caddy: el de la imagen del frontend y el proxy. A cambio, la imagen del frontend se prueba sola y no depende de cómo se exponga.
- Cuando el entorno salga a Internet (M03-T03), cambia quién termina el TLS y qué direcciones son de confianza; el resto del Compose se mantiene.

## Alternativas descartadas

- **Reutilizar Nginx Proxy Manager**: ya estaba en el servidor, pero no se usa, publica en todas las interfaces y se configura a mano en su base de datos: no queda en el repositorio ni se puede probar.
- **Publicar cada servicio en `127.0.0.1` y un proxy en el anfitrión**: más piezas fuera de Compose, y el arranque dejaría de ser un solo comando.
- **Un bucket de un proveedor externo**: añade una cuenta, un coste y secretos de terceros para un entorno que aún no guarda ficheros (M05). Se reconsidera con las copias de seguridad (M03-T06).
- **Compilar el frontend con las URL dentro**: una imagen por dominio, contra el ADR 0006.
- **Un perfil `staging` que copie `prod`**: dos ficheros que mantener iguales, y un despiste abriría Swagger o quitaría el OTP en pruebas.
- **`keycloak-config-cli` ya en esta tarea**: otra imagen con credenciales de administración del realm, sin haber medido todavía cuántos cambios del realm hay que repetir a mano.
- **Certificados de Let's Encrypt con reto DNS**: exige un dominio público y un token del proveedor de DNS en el servidor; es parte de la decisión de exponerlo.
