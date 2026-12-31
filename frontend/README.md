# Frontend de Dentasoft

Angular 22 sin SSR, con Angular Material y CDK ([ADR 0008](../docs/adr/0008-frontend-angular-material.md)), Transloco para los textos y pnpm. Se despliega en Vercel.

## Requisitos

- Node 24 (versión en `.nvmrc`) y pnpm (versión en `packageManager` de `package.json`).

## Comandos

```powershell
pnpm install
pnpm start                 # http://localhost:4200, con la API en localhost:8080
pnpm lint                  # ESLint, incluida la regla de textos sin Transloco
pnpm test --watch=false    # tests de los scripts (node --test) y de la app (Vitest)
pnpm build                 # exige las variables de «Configuración»; no admite argumentos
pnpm format                # aplica Prettier (pnpm format:check solo comprueba)
pnpm api:gen               # regenera src/app/api desde el OpenAPI del backend local
```

El build falla si el paquete inicial pasa del límite de `angular.json`, que está a propósito cerca de lo que ocupa hoy. Antes de subirlo, mide qué ha entrado con `pnpm exec ng build --stats-json` y explícalo en el PR ([ADR 0044](../docs/adr/0044-limite-del-paquete-inicial.md)).

## Si `pnpm install` falla con el error 448 en Windows

**Cómo reconocerlo**: `pnpm install` termina con `ERR_PNPM_CMD_SHIM_READ_MANIFEST` y `os error 448`, o con «La ruta no se puede recorrer porque contiene un punto de montaje no confiable». Borrar `node_modules` no lo arregla.

**Compruébalo** en la misma terminal. Crea un junction de prueba en la carpeta temporal, lee a través de él y lo borra:

```powershell
$d = Join-Path $env:TEMP "junction-$PID"
New-Item -ItemType Directory "$d\real" | Out-Null
Set-Content "$d\real\f.txt" 'El junction funciona'
New-Item -ItemType Junction "$d\link" -Target "$d\real" | Out-Null
Get-Content "$d\link\f.txt"
[IO.Directory]::Delete("$d\link"); Remove-Item "$d\real\f.txt", "$d\real", $d
```

- Si escribe «El junction funciona», la terminal está bien y el problema es otro.
- Si da el error del punto de montaje, la causa es la terminal. **No ejecutes `pnpm install` en ella**: puede dejar `node_modules` a medias.

**Solución**:

1. Cierra todas las ventanas de la terminal. Comprueba en el Administrador de tareas que no queda ninguno de sus procesos.
2. Ábrela desde el menú Inicio, no desde un instalador ni desde otra terminal afectada.
3. Repite la comprobación y, si pasa, `pnpm install`.

No hace falta desactivar ninguna protección de Windows, usar una terminal de administrador ni cambiar la configuración de pnpm.

**Por qué pasa**

- **Demostrado** (31 de diciembre de 2026):
  - La terminal (SCM 0.2.0) y todo lo que se abría desde ella tenían activa RedirectionGuard, una protección de Windows que impide seguir junctions creados sin permisos de administrador. pnpm enlaza así los paquetes de `node_modules`. Los procesos hijos la heredan.
  - VS Code, abierto a la vez, no la tenía.
  - Al cerrar SCM y abrirlo desde el menú Inicio, el junction y `pnpm install` volvieron a funcionar, sin ningún otro cambio.
- **Probable, sin demostrar**: la terminal heredó la protección del instalador de SCM, que la abrió al terminar de actualizarse. Se hizo con Inno Setup 6.7, que [la activa en su propio proceso](https://jrsoftware.org/ishelp/topic_setup_redirectionguard.htm) y, si se instala sin permisos de administrador, [la pasa a los programas que abre](https://jrsoftware.org/files/is6-whatsnew.htm). Si es así, volverá a pasar cuando una actualización abra la terminal: ciérrala y ábrela desde Inicio.

## Cliente de la API

`src/app/api/` es código generado con [ng-openapi-gen](https://github.com/cyclosproject/ng-openapi-gen) a partir del OpenAPI del backend. **Va en el repositorio y no se edita a mano**. ESLint, Prettier y las revisiones de código no lo incluyen.

- **Cuándo regenerarlo**: en el mismo PR que cambia un endpoint o un DTO del backend. Así el cliente nunca se desfasa de la API.
- **Cómo**: arranca el backend con el perfil local (`cd backend; .\mvnw.cmd spring-boot:run`, o el servicio `app` de Compose, que recibe las variables de `infra/.env`: `docker compose -f compose.yml -f compose.local.yml --profile app up -d --build --wait app` desde `infra/`) y ejecuta `pnpm api:gen`. Después, para el servicio con `docker compose … stop app`. Por defecto lee `http://localhost:8080/v3/api-docs`; para leer otra URL, usa la variable `DENTASOFT_API_DOCS_URL`.
- **Respuestas en JSON**: el backend documenta sus respuestas como `application/json` (`springdoc.default-produces-media-type`). Con `*/*`, ng-openapi-gen las pediría como `blob` y el cliente no leería el cuerpo.
- **Sin URL en el código**: `scripts/api-gen.mjs` quita `servers` del documento antes de generar, para que no quede ninguna URL escrita. La app fija la URL base del cliente desde `config.json` con `provideApiClient()` (`src/app/core/config/api-client.ts`). `no-hardcoded-urls` también revisa el código generado. Solo ignora en él las líneas que son enteramente comentario, como los enlaces a documentación. Para decidirlo usa el parser de TypeScript, así que una línea que mezcla un comentario y código se revisa igual.
- La configuración del generador está en `ng-openapi-gen.json`. Los ficheros que dejan de generarse se borran solos.

## Estructura

| Carpeta             | Contenido                                                                              |
| ------------------- | -------------------------------------------------------------------------------------- |
| `src/app/core/`     | Configuración, login y sesión, clínica activa, interceptor, i18n, iconos y layout base |
| `src/app/shared/`   | Componentes, directivas y pipes reutilizables                                          |
| `src/app/api/`      | Cliente generado con `pnpm api:gen` (ver «Cliente de la API»)                          |
| `src/app/features/` | Una carpeta por módulo funcional, con carga diferida                                   |
| `src/assets/i18n/`  | Textos (`es.json`)                                                                     |
| `src/assets/icons/` | Iconos SVG servidos desde el propio build                                              |
| `src/styles.scss`   | Tema de Material 3 (`mat.theme`) ajustado a `DESIGN.md`                                |
| `src/styles/`       | Paletas generadas y tokens de diseño (`--ds-*`) de `DESIGN.md`                         |
| `scripts/`          | Generación de `config.json`, de la CSP y del cliente de la API, y sus tests            |

## Configuración

Ninguna URL ni dominio se escribe en `src/` ([ADR 0006](../docs/adr/0006-dominio-intercambiable.md)); un test (`scripts/no-hardcoded-urls.test.mjs`) detecta URL absolutas (`http`, `https`, `ws`, `wss`), URL sin protocolo (`//host`) y el dominio actual. En los tests solo valen dominios `.test`. Las URL salen de variables de entorno:

| Variable                       | Uso                                                      | En desarrollo           |
| ------------------------------ | -------------------------------------------------------- | ----------------------- |
| `DENTASOFT_URLS_API`           | URL base de la API                                       | `http://localhost:8080` |
| `DENTASOFT_URLS_AUTH`          | URL de Keycloak                                          | `http://localhost:8180` |
| `DENTASOFT_S3_PUBLIC_ENDPOINT` | URL de las descargas de documentos, la misma del backend | `http://localhost:8333` |

- **La CSP abre el origen de las descargas solo en `img-src` y `frame-src`**: el visor de documentos muestra las imágenes con `<img>` y los PDF en un `<iframe>`, siempre sobre una URL firmada de ese origen. Nunca en `connect-src` ni en `default-src` ([ADR 0034](../docs/adr/0034-descarga-de-documentos-desde-el-navegador.md)). `scripts/csp.test.mjs` lo verifica.
- `scripts/runtime-config.mjs` escribe `public/config.json` con esas URL (el fichero no se versiona) y la app lo carga al arrancar. Cambiar de dominio es cambiar las variables y volver a desplegar, sin tocar código.
- `pnpm start` usa `localhost` si faltan las variables. **`pnpm build` falla si falta alguna**, si no es una URL absoluta o si no usa `https`.
- **Vercel**: define las tres variables en _Settings → Environment Variables_ para **Production y también para Preview**; si no, los despliegues de vista previa fallan en el build.
- **CI** (M00-T07): el build usará dominios reservados `.test`, por ejemplo `https://api.dentasoft.test`.

## Login y sesión

El login es con Keycloak (realm `dentasoft`, cliente público `dentasoft-web`), por redirección, con código y PKCE ([angular-auth-oidc-client](https://github.com/damienbod/angular-auth-oidc-client), `src/app/core/auth/`).

- **Tokens en `sessionStorage`**, nunca en `localStorage`: terminan con la pestaña.
- **Renovación con el refresh token**, sin iframes de Keycloak (`silentRenew` sin `silentRenewUrl` y sin `checkSession`), así que la CSP mantiene `frame-src 'none'`. Sin `offline_access`: la sesión termina con la de Keycloak.
- **Cerrar sesión** cierra también la sesión de Keycloak (`end_session_endpoint`). Antes de salir, borra todo `sessionStorage` y el estado en memoria (clínica activa y `/me`).
- **Interceptor** (`src/app/core/http/api-interceptor.ts`): añade `Authorization` solo a las peticiones cuyo origen, ya analizada la URL, es exactamente el de `apiUrl`, nunca por prefijo del texto. `X-Clinic-Id` va solo a `/api/v1/clinic/**`.
  - Un 401 renueva el token una vez y repite la petición. Si Keycloak rechaza el refresh token, o la petición repetida vuelve a dar 401, la sesión ha terminado: vuelve al login y, tras él, a la misma página. Si Keycloak o la red no responden, la sesión sigue: la librería conserva los tokens en ese caso y lo vuelve a intentar.
  - Un 403 de `/api/v1/clinic/**` vuelve a leer `/me`, una sola vez aunque fallen varias peticiones a la vez. El backend da la misma respuesta cuando rechaza la clínica y cuando falta el rol, así que solo si la clínica ya no se puede usar (membresía terminada o clínica suspendida) se va al selector.
- **Clínica activa** (`src/app/core/clinic/active-clinic.ts`): sale de `GET /api/v1/me`. Con una sola clínica se elige sola; con varias, el selector (`/clinica`) las muestra, incluidas las suspendidas (marcadas y sin poder elegirse), y las invitaciones pendientes, que se aceptan allí. Un `PLATFORM_ADMIN` sin clínicas ni invitaciones va a `/configuracion/plataforma`. Cambiar de clínica vuelve a crear la página, así que cada pantalla lee los datos de la clínica nueva.
- **Guardias y menú**: las guardias (`guards.ts`) y el menú por rol (`core/layout/navigation.ts`) son solo comodidad. La seguridad está en el backend, que comprueba el token, la membresía y el rol en cada petición.

## Apartado de Configuración

- **Rutas** (`src/app/features/configuration/`): `/configuracion` con una sección por ruta (`clinica`, `usuarios`, `profesionales`, `plataforma`). La antigua `/plataforma` redirige a `/configuracion/plataforma`, y `/clinica` sigue siendo el selector de clínica.
- **Secciones visibles**: las da el backend según la matriz de [`docs/plan/configuracion.md`](../docs/plan/configuracion.md): `GET /api/v1/clinic/configuration/sections` con el rol de la clínica activa y, para `PLATFORM_ADMIN`, `GET /api/v1/platform/configuration/sections`. Abrir por URL una sección que no se ve lleva a `/configuracion/sin-acceso`; la API de esa sección responde 403 igualmente. Una sección nueva necesita su fila en `ConfigurationSection` (backend) y su entrada en `SECTIONS` y en las rutas (`configuration.routes.ts`).
- **Formularios** (`src/app/shared/forms/`): `toSaveFailure` pone en cada control los errores de validación del servidor (`errors[{field, message}]` del ProblemDetail) y devuelve el motivo del fallo; `<app-form-actions>` muestra ese motivo (también el de un conflicto de versión, 409) y los botones de guardar y descartar. Una sección que el usuario solo ve no los muestra.
- **Secretos** (`<app-secret-field>`): solo muestra «configurado» o «sin configurar», y cuándo y quién lo cambió por última vez. Nunca muestra ningún carácter del secreto, ni recibe el valor guardado: su valor en el formulario es el secreto nuevo que se escribe, o `null` para conservar el guardado.

## Sistema de diseño

El sistema de diseño está en [`DESIGN.md`](../DESIGN.md), en la raíz del repositorio: sus tokens son los valores normativos y `src/styles/_tokens.scss` los refleja como variables `--ds-*`. Si cambia un token, se cambian los dos en el mismo PR.

- **Tema** (`src/styles.scss`): los tokens de sistema de Material (`--mat-sys-*`: colores y esquinas) apuntan a las variables `--ds-*`. Los botones, botones de icono, FAB y chips tienen esquinas de 4 px, y los menús y diálogos, de 6 px, también `corner-full`, así que Material no dibuja ninguna píldora. La densidad es -1.
- **Sin ripple ni animaciones** (`core/theme/theme.ts`): `provideTheme()` desactiva el ripple (`MAT_RIPPLE_GLOBAL_OPTIONS`) y las animaciones de Material (`MATERIAL_ANIMATIONS`).
- **Paletas** (`src/styles/_theme-colors.scss`): generadas con `ng generate @angular/material:theme-color` desde el primario `#0f766e`, el terciario `#475569` (`text-secondary`) y los neutros y el error de `DESIGN.md`. No se editan a mano: se vuelven a generar.
- **Nada escrito a mano**: colores, espaciados, bordes, radios y pesos de letra salen de las variables. Quedan como valores propios los anchos de cada componente (de un campo, de una muestra de color) y los cortes de las `@container`, que en CSS no pueden usar variables.
- **Guardián** (`scripts/design-rules.test.mjs`, dentro de `pnpm test`): falla si un `.scss` o los estilos de un componente tienen un `border-radius` mayor de 6 px o en forma de píldora (`999px`, `50vh`…), un `50%` fuera de un selector de avatar o de punto (`.avatar`, `.status-dot`), un override de forma de Material (`*-shape`, `corner-*`) que rompa lo mismo, o una `transition` o un `@keyframes` que cambie algo distinto de color, fondo, sombra u opacidad. Una `transition` sin propiedad cuenta como `all`.
- **Comprobar `DESIGN.md`**: `npx --yes -p @google/design.md designmd lint DESIGN.md` desde la raíz, sin instalarlo. En Windows hay que usar el binario `designmd`: `design.md` abre el fichero con el programa asociado a `.md` en lugar de ejecutar el linter.

## Seguridad en Vercel

`vercel.json` define la reescritura de SPA a `index.html` y las cabeceras de seguridad. La reescritura excluye las rutas que acaban en una extensión de fichero del build (`.js`, `.css`, `.json`, `.svg`, `.woff2`…; la lista está en `vercel.json`), así que ninguna ruta de la app debe acabar así: un fichero que no existe, como un chunk de una versión anterior, da 404 en lugar de devolver `index.html` con la caché larga de los ficheros con hash.

- **CSP en dos capas**. La cabecera de `vercel.json` no nombra ningún dominio (Vercel no lee variables en ese fichero) y lleva `frame-ancestors 'none'`, que solo funciona en cabecera. Las dos capas llevan `frame-src 'none'`: la sesión se renueva con el refresh token, sin iframes de Keycloak. Tras el build, `scripts/csp.mjs` añade a `index.html` una CSP en `<meta>`, lo primero de `<head>`, que limita `connect-src` a la API y a Keycloak de ese build. El navegador aplica las dos: una petición debe cumplir ambas.
- `config.json` y la CSP del `<meta>` se generan juntos en el build. La imagen de contenedor no usa ninguno de los dos: genera `config.json` y la CSP al arrancar, a partir de las mismas variables (ver «Imagen de contenedor»).
- `style-src` admite `'unsafe-inline'` porque Angular inyecta los estilos de los componentes en tiempo de ejecución. Los scripts no: `inlineCritical` está desactivado en `angular.json` porque genera `<link … onload="…">`, un manejador en línea que `script-src 'self'` bloquea.
- `X-Frame-Options: DENY`, HSTS, `nosniff`, `Referrer-Policy`, `Permissions-Policy` y `Cross-Origin-Resource-Policy`.
- **`Cross-Origin-Opener-Policy: same-origin`** funciona porque el login con Keycloak es **por redirección** (M02-T07). Un login en ventana emergente rompería con esta cabecera: no lo cambies a popup sin revisar la COOP.
- **Caché**: `config.json` va con `Cache-Control: no-cache`, para que un cambio de variables y un redespliegue se vean al momento. Los ficheros con hash (`main-*`, `chunk-*`, `polyfills-*`, `styles-*` y `media/`) van con caché larga e inmutable.

## Ayuda y guía de uso

`/ayuda` muestra las páginas de [`docs/guia/`](../docs/guia/README.md). `start`, `watch`, `build` y `test` ejecutan antes `scripts/guide/build.mjs` (también `pnpm guide:build`), que las convierte y deja el resultado en `generated/guide/`, fuera de Git. Si se llama a `ng` directamente, hay que ejecutarlo antes.

## Imagen de contenedor

El entorno de pruebas del servidor de casa (M03-T02) sirve el frontend desde una imagen propia, `ghcr.io/<propietario>/dentasoft-frontend:<sha-del-commit>`, que la CI publica al fusionar en `main` un cambio del frontend. El [`Dockerfile`](Dockerfile) compila con `ng build` y deja los ficheros en una imagen de [Caddy](https://caddyserver.com/) que escucha en el puerto 8080, sin TLS: el TLS y `Strict-Transport-Security` son del proxy que tiene delante.

```powershell
docker build -t dentasoft-frontend:local --build-context guia=docs/guia frontend   # desde la raíz del repositorio
bash frontend/docker/probar-imagen.sh                 # construye la imagen y la prueba
```

- **La guía de uso está fuera de `frontend/`** ([ADR 0046](../docs/adr/0046-ayuda-dentro-de-la-aplicacion.md)): entra como el contexto de build `guia`. Sin él, la imagen no se construye.
- **Las URL se leen al arrancar, no al compilar** ([ADR 0006](../docs/adr/0006-dominio-intercambiable.md)). La imagen no lleva ningún dominio: el contenedor recibe `DENTASOFT_URLS_API`, `DENTASOFT_URLS_AUTH` y `DENTASOFT_S3_PUBLIC_ENDPOINT`, y Caddy responde con ellas `/config.json` y la cabecera `Content-Security-Policy`. La misma imagen vale para cualquier entorno.
- **Qué URL acepta**: `https`, con un nombre de host en minúsculas (letras, dígitos, puntos y guiones), sin credenciales, consulta ni fragmento; la misma regla que `scripts/runtime-config.mjs`. Esos valores acaban dentro de un JSON y de una cabecera, así que con cualquier otra cosa el contenedor no arranca. El mensaje nombra la variable y no repite su valor ([`docker/docker-entrypoint.sh`](docker/docker-entrypoint.sh)).
- **Mismas cabeceras y mismas rutas que en Vercel** ([`docker/Caddyfile`](docker/Caddyfile)): la CSP, `nosniff`, `X-Frame-Options`, `Referrer-Policy`, `Permissions-Policy`, COOP y CORP, la caché y la vuelta a `index.html`. Aquí la CSP va en una sola capa, en la cabecera, con `connect-src` limitado a los dos orígenes, e `img-src` y `frame-src` al de las descargas. No se envía la cabecera `Server`. `scripts/container-headers.test.mjs` (dentro de `pnpm test`) falla si `vercel.json` y el `Caddyfile` dejan de coincidir.
- **Sin privilegios**: usuario sin root (UID 10001), y funciona con el sistema de ficheros de solo lectura y sin capacidades. Solo escribe en `/tmp`.
- **`probar-imagen.sh`** arranca el contenedor así y le pregunta por HTTP: `config.json`, las cabeceras, una ruta de la app, un fichero que no existe y las URL que debe rechazar. La CI lo ejecuta en el job `frontend-image`, antes de escanear la imagen con Trivy.

## Licencias de terceros

Los iconos de `src/assets/icons/` son de Material Icons (Google, Apache License 2.0). Ver [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

## Idioma y formato

- `lang="es"` en `index.html`, locale `es` registrado para fechas y números (`LOCALE_ID`) y euro como moneda por defecto.
- Transloco con `es` como idioma por defecto y de reserva. Ningún texto visible se escribe a mano: la regla `@angular-eslint/template/i18n` falla con texto o atributos literales en las plantillas. Es la regla de la i18n nativa de Angular: arréglalo con una clave de Transloco, **nunca** con un atributo `i18n` ni con `pnpm lint --fix`. No detecta literales dentro de `{{ }}`.
