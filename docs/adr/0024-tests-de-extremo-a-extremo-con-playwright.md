# 0024 — Tests de extremo a extremo con Playwright, en contenedor y sobre el compose de pruebas

Fecha: 2026-12-05 · Estado: aceptada

## Contexto

Hasta M03-T07 ningún test recorría la aplicación entera:

- **El backend se prueba con un Keycloak falso** (`FakeKeycloak`). Nada comprobaba el realm real, sus acciones obligatorias ni los emails que envía.
- **El test de humo del frontend corre en jsdom** (#171, #176). No carga el bundle optimizado ni pasa por la CSP de la imagen.
- **El flujo de M02-T08 se probó a mano**: crear una clínica, invitar a su administrador y que este invite a un odontólogo, cada uno con su contraseña y su OTP.
- **La imagen del frontend solo acepta URL `https://`**, así que un stack con esa imagen necesita TLS delante.
- **El perfil `local` del backend apaga el OTP de las invitaciones**: un test con ese perfil no probaría lo que se despliega.

## Decisión

- **Playwright, en un paquete propio (`e2e/`)** con su `package.json` y su lockfile. No entra en `frontend/` ni en su imagen. Solo se instala Chromium.
- **El stack es el compose de pruebas más un fichero**: `compose.yml` + `compose.staging.yml` + [`compose.e2e.yml`](../../infra/compose.e2e.yml). Los tests pasan por el mismo proxy, las mismas imágenes y los mismos perfiles (`prod,staging`) que se despliegan. El fichero nuevo solo añade Mailpit, los usuarios inventados de `keycloak/local/` y el contenedor de los tests, y quita los puertos publicados.
- **Proyecto de Compose propio (`dentasoft-e2e`) y nada publicado en el host.** Convive con el stack de desarrollo local y con el entorno de pruebas.
- **Los correos solo pueden ir a Mailpit**: `compose.e2e.yml` fija el SMTP de Keycloak, diga lo que diga el fichero de variables.
- **Los tests corren en un contenedor de la red del proxy** ([`e2e/Dockerfile`](../../e2e/Dockerfile)), igual en la CI que en un PC con Windows. Los tres nombres públicos son dominios reservados `.test`, alias del proxy en esa red.
- **Chromium confía en la CA de Caddy de ese stack.** [`stack.sh`](../../infra/e2e/stack.sh) copia el certificado raíz del volumen del proxy y la imagen lo añade a la base NSS del usuario. No se usa `ignoreHTTPSErrors`: un certificado inválido hace fallar el test.
- **La imagen de los tests se construye desde el lockfile**, así que el navegador siempre es el de la versión de `@playwright/test` instalada.
- **Secretos al azar en cada stack**, generados con `openssl rand` y borrados con el stack. Solo hay datos inventados.
- **El OTP se calcula con `node:crypto`** (RFC 6238), sin otra dependencia. Un secreto da un código por periodo: para el siguiente se espera a que empiece otro periodo, porque Keycloak rechaza un código repetido.
- **Como mucho un reintento, y solo en la CI.** Un test que lo necesita queda marcado como inestable (*flaky*) en el log y en las anotaciones del job.
- **El job `e2e` es parte de `ci-ok`.** Si falla, sube el informe y las trazas como artefacto durante 7 días.

## Consecuencias

- Un cambio en `compose.staging.yml` o en el `Caddyfile` de pruebas se prueba antes de desplegarse. A cambio, ese cambio también puede romper los tests.
- El job tarda varios minutos: construye las dos imágenes (con la caché de los jobs `image` y `frontend-image`) y Keycloak arranca en modo producción.
- El administrador de plataforma es el mismo en todas las ejecuciones contra un stack. Su secreto de OTP se guarda en un volumen del stack para que un reintento, o una segunda ejecución, pueda entrar.
- Los artefactos de un fallo son públicos, como el repositorio. Contienen datos inventados y contraseñas de un stack que ya no existe.
- Los selectores de las páginas de Keycloak son los identificadores de su tema por defecto. Una versión nueva de Keycloak, o un tema propio, puede obligar a cambiarlos en `e2e/support/keycloak.ts`.
- `infra/e2e/imagenes.env` fija la imagen de Mailpit con etiqueta y digest. Se actualiza a mano, a la vez que `infra/.env.example`.

## Alternativas descartadas

- **Playwright dentro de `frontend/`**: mete la dependencia y el navegador en el paquete que se despliega, y los tests no son solo del frontend.
- **Un compose de e2e independiente**: repetiría el proxy, el frontend, el backend y Keycloak de `compose.staging.yml`, y los dos ficheros acabarían siendo distintos.
- **El perfil `local` con `start-dev`**: más rápido, pero sin OTP en las invitaciones, sin TLS y sin la imagen del frontend.
- **Ejecutar Playwright en el runner, sin contenedor**: obligaría a publicar puertos, a resolver los nombres con `/etc/hosts` y a instalar la CA en el sistema. En Windows, además, habría que añadir la CA al almacén de certificados del usuario.
- **La imagen oficial de Playwright**: su versión tendría que coincidir a mano con la del lockfile en cada actualización.
- **`ignoreHTTPSErrors` o `--ignore-certificate-errors-spki-list`**: aceptarían certificados inválidos.
