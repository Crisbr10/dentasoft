# 0045 — Capturas y comprobaciones de la guía de uso

Fecha: 2026-12-31 · Estado: aceptada

## Contexto

La guía de uso (`docs/guia/`) cita botones, enseña pantallas y dice quién puede hacer cada cosa. Todo eso cambia con la aplicación, y nadie relee la guía entera en cada PR. Sin comprobaciones se quedaría vieja sin que nadie lo notara.

Las capturas traen dos problemas más. Hechas a mano, acabarían con datos reales o sin rehacer. Hechas por un test, cambiarían en cada PR por la fecha del día, un nombre al azar o el suavizado de una letra.

## Decisión

**1. Las capturas se guardan en Git, junto a las páginas**: `docs/guia/capturas/<página>/<paso>.png`. Así la Ayuda (M00-T25) las empaqueta tal cual, y un PR enseña la imagen de antes y la de después.

**2. Solo las escribe `bash infra/e2e/stack.sh guia`.** Ejecuta `e2e/tests/guide.spec.ts`, que sigue los pasos de cada página en la aplicación. Para que no cambien sin motivo:

- Los nombres inventados son siempre los mismos, y las citas van en un lunes fijo y lejano (07/01/2030). El recorte deja fuera la barra superior y el menú, donde sale el nombre de la clínica, que es otro cada vez.
- Se hacen en el contenedor de los tests, con la versión de Chromium del lockfile y una sola fuente, Liberation Sans.
- Una captura solo se reescribe si se ve distinta. Cada píxel admite una diferencia pequeña de color, la del suavizado de un borde, y basta uno que la pase. Con un margen de 60 píxeles, una tilde o un punto de más no se notaban.

**3. En la CI, una captura desactualizada avisa y no bloquea.** El job `e2e` sigue los pasos en cada PR que cambia la aplicación:

| Qué pasa | Resultado |
| --- | --- |
| La pantalla se ve distinta | Aviso en las anotaciones y en el resumen, con la página, el paso y un enlace a las dos imágenes |
| Falta la captura, un paso no se puede seguir o no existe lo que hay que marcar | Falla |

**4. Lo que hay que pulsar lo marca el test**, con un recuadro que dibuja en la página justo antes de la captura. Usa el mismo localizador con el que después lo pulsa: si el botón se mueve, la marca se mueve con él, y si desaparece, el test falla.

**5. Doble resolución y 100 kB como máximo.** Las siete primeras, con `deviceScaleFactor: 2`, pesan entre 28 y 73 kB. El límite obliga a recortar la zona del paso en lugar de la pantalla entera.

**6. `frontend/scripts/guide` comprueba las páginas contra el código**: pantallas, roles, enlaces, capturas y textos. Las reglas para quien escribe están en [`docs/guia/README.md`](../guia/README.md#qué-se-comprueba). Lo que se decide aquí:

- **«…» se reserva para los textos de la pantalla.** El test no adivina si unas comillas citan un botón o una frase: lo que va dentro tiene que ser un texto completo de `es.json` o un error del backend (`problemDetail.*` de `messages.properties`), que la pantalla muestra tal cual.
- **Las pantallas salen de las rutas de Angular**, leídas con el analizador de TypeScript. Una ruta escrita de una forma que no conoce es un error, no una pantalla que se salta. Las redirecciones no cuentan.
- **Una página puede estar pendiente mientras lo esté su tarea.** Si la tarea pasa a `hecho` sin la página, falla.

**7. Sin dependencias nuevas.** Playwright ya compara imágenes, y `typescript` ya está en el frontend.

## Consecuencias

- Cambiar el texto de un botón que cita la guía rompe la CI hasta que se corrige la página.
- Una pantalla nueva obliga a decidir en qué página se explica, aunque se escriba más tarde.
- Una página nueva con capturas necesita su recorrido en `guide.spec.ts`. El job `e2e` tarda algo más por cada una.
- Una captura puede quedarse vieja si nadie atiende el aviso. Por eso `/terminar-tarea` lo mira, y al cerrar un módulo se regeneran las suyas.
- El historial de Git crece con cada captura que cambia de verdad.
- **Límite conocido**: si un botón desaparece de una pantalla pero su texto sigue en otra («Guardar»), la comprobación de textos no lo ve. Solo lo detecta `guide.spec.ts`, y solo en los pasos que recorre.

## Alternativas descartadas

- **Bloquear el PR cuando una captura se ve distinta**: cada versión nueva de Chromium y cada retoque de estilo obligaría a rehacerlas todas.
- **Que la CI suba las capturas nuevas al PR**: necesita permiso de escritura en el repositorio, y nadie las miraría antes de publicarlas.
- **Guardarlas fuera de Git o en Git LFS**: otra pieza que mantener para unos pocos MB, y la Ayuda las necesita al compilar.
- **Fijar el reloj del navegador**: el del servidor seguiría en hoy, y el token de la sesión dejaría de ser válido.
- **Marcar los botones con un editor de imágenes, o con coordenadas en la página**: las dos cosas se quedan viejas en cuanto se mueve un botón.
- **Adivinar qué comillas citan la pantalla** (por el verbo de delante o por parecido): fallaría sin razón o dejaría pasar un botón que ya no existe.
