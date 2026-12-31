# 0046 — Ayuda dentro de la aplicación

Fecha: 2026-12-31 · Estado: aceptada

## Contexto

La guía de uso está en `docs/guia/`, en Markdown. Quien trabaja en una clínica no entra en GitHub: tiene que leerla dentro de Dentasoft, sin que nadie la escriba dos veces. El texto de un fichero no puede acabar como HTML en una aplicación con datos de salud, ni obligar a relajar la CSP. Y quien aún no ha aceptado su invitación también la necesita.

## Decisión

**1. La guía se convierte al compilar, en datos y no en HTML.** `frontend/scripts/guide/build.mjs` lee las páginas escritas y genera un módulo por página, un índice del buscador y las capturas. Los componentes de `features/help` dibujan cada bloque con una plantilla de Angular, sin `innerHTML`. `marked` solo se usa para leer el Markdown (su analizador, nunca su generador de HTML), con versión exacta y en `devDependencies`: no llega al navegador.

**2. Lo que admite una página es una lista cerrada.** Lo demás hace fallar la compilación con el fichero y la línea, también un enlace que no va a otra página escrita, a un apartado o a `https://`. El trabajo `guide` de la CI ejecuta la conversión: un PR que solo cambia `docs/guia/` no compila el frontend, y el fallo aparecería ya en `main`.

**3. `/ayuda` se abre sin sesión.** Está fuera de `sessionGuard`, no llama a la API y no redirige a Keycloak, ni siquiera si la sesión caduca mientras se lee. Con sesión, la portada se ordena según los roles. «Plataforma» solo se destaca a `PLATFORM_ADMIN`, pero no es secreta.

**4. El buscador trabaja en el navegador.** El índice se descarga la primera vez que se usa. Lo que se escribe no se envía ni aparece en la dirección.

**5. Lo que no se descarga se dice, con «Reintentar».** Si vuelve a fallar y el servidor responde, es que se desplegó una versión nueva con la pestaña abierta y los ficheros ya no existen: la página se recarga. Sin conexión no se recarga, porque aparecería el error del navegador. Una captura que falta se sustituye por su texto alternativo.

**6. La imagen recibe la guía como otro contexto de build** (`--build-context guia=docs/guia`), para que el contexto principal siga siendo solo `frontend/`. Sin él, la imagen no se construye.

**7. La ayuda al lado de la pantalla es un solo `<dialog>`**, en el marco de la aplicación. Con sitio se abre con `show()`, como una columna más; sin él, con `showModal()`, y es el navegador quien retiene el foco y deja el fondo fuera del alcance del teclado y del lector de pantalla. Al cambiar de ancho pasa de una forma a la otra sin tocar la pantalla: no se vuelve a crear nada de lo que hay debajo.

- Cada página dice en su cabecera de qué pantallas es la guía principal (`principal`). La lista va en la primera descarga y el contenido no: si este falta, el panel aún sabe a qué guía enlazar.
- A diferencia de `/ayuda`, el panel nunca recarga la página, porque puede haber algo sin guardar. Si reintentar no sirve y el servidor responde, explica que hay una versión nueva, pide guardar antes de recargar y ofrece la guía en otra pestaña.

## Consecuencias

- Una página nueva aparece en la Ayuda al fusionarla y desplegar, sin tocar código. Una pendiente no se ve.
- El paquete inicial crece 0,45 kB (901,63 kB en total, con el límite de aviso en 920 kB): la Ayuda, cada guía y el índice se cargan aparte.
- El panel y su botón añaden unos 13 kB más: 914,29 kB en total.
- La guía es pública para quien llegue a la aplicación. Por eso no puede contener nada interno.
- Una pestaña nueva no tiene la sesión de la otra, que vive en `sessionStorage`: la Ayuda abierta así enseña la portada general.
- El índice crece con la guía. Con unas 30 páginas sigue siendo una descarga pequeña; si dejara de serlo, habría que partirlo.

## Alternativas descartadas

- **Convertir a HTML y mostrarlo con `innerHTML`**: menos código, pero el contenido de un fichero pasaría a ser marcado de la aplicación.
- **Leer el Markdown en el navegador**: añade el analizador a la descarga y deja los errores para el usuario.
- **Un analizador propio**: menos dependencias, pero más errores en un formato con muchos casos.
- **Un sitio de documentación aparte**: otro despliegue y otro dominio, y sin ayuda al lado de la pantalla.
- **`mat-sidenav` para el panel**: necesita otro contenedor alrededor de la pantalla, y pasar de «al lado» a «encima» depende de cómo gestiona el foco esa versión. `<dialog>` lo hace el navegador.
- **Copiar la guía dentro de `frontend/`**: dos copias que se separarían.
