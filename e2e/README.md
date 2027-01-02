# Tests de extremo a extremo

Tests con [Playwright](https://playwright.dev) contra el stack completo: las imágenes del backend y del frontend, Keycloak real, el proxy con TLS y Mailpit. Las decisiones están en el [ADR 0024](../docs/adr/0024-tests-de-extremo-a-extremo-con-playwright.md).

Solo datos inventados: cada ejecución crea su clínica y sus personas, con dominios `.test`.

## Qué prueban

| Fichero | Qué comprueba |
| --- | --- |
| `tests/smoke.spec.ts` | El bundle de producción arranca en Chromium, lleva al login de Keycloak y no deja errores en la consola (tampoco de la CSP) |
| `tests/invitation-flow.spec.ts` | El administrador de plataforma entra con contraseña y OTP, crea una clínica e invita a su administradora. Ella acepta desde el email, con su contraseña y su OTP, e invita a una odontóloga, que acepta igual |
| `tests/home.spec.ts` | La administradora de una clínica nueva ve en «Inicio» lo que falta. Un punto la lleva a su parte de la pantalla y, al volver, ya está hecho. Oculta la lista con el teclado y la muestra otra vez sin perder el foco, y oculta sigue en otro ordenador. Recepción ve los accesos directos. Ni Recepción ni quien la oculta piden el resumen al servidor. Pasa axe |
| `tests/patients-flow.spec.ts` | La odontóloga dueña de una clínica nueva busca un paciente, lo da de alta y abre su ficha, que avisa de «Alergias: no consta». Añade una alergia grave, la alerta de la cabecera la muestra al momento y sigue ahí al volver a encontrarlo. Con las respuestas de ese paciente retenidas, pasa de una ficha a otra con el buscador: al llegar tarde, no se pintan en la ficha del segundo. A medio escribir los antecedentes, cambiar de ficha pregunta: cancelar conserva lo escrito y salir lo descarta. Si sale sin esperar a un guardado que luego falla, un aviso lo dice en la otra ficha |
| `tests/privacy-legal-texts.spec.ts` | La administradora de una clínica nueva publica en «Privacidad y RGPD» la primera versión del texto legal de una finalidad, con vista previa y confirmación, y la corrige publicando la versión 2, que contiene HTML y se muestra como texto plano. La versión 1 sigue igual entre las anteriores |
| `tests/document-download.spec.ts` | La odontóloga dueña de una clínica nueva sube dos documentos desde el navegador (CORS con `X-File-Name`) y descarga uno con su URL firmada, directamente del almacenamiento, con las cabeceras de una descarga. Una parte del fichero (`Range`, como la pide un visor de PDF) también pasa por toda la cadena. SeaweedFS rechaza otra firma y el relé, todo lo que no sea una descarga firmada |
| `tests/documents-screen.spec.ts` | En la pestaña «Documentos» de la ficha, la odontóloga sube una imagen arrastrándola y un PDF de varias páginas eligiéndolo. La respuesta del antivirus llega sola. El visor muestra la imagen y el PDF desde el almacenamiento, la descarga usa un nombre neutro, no hay violaciones de la CSP y la pestaña y el visor pasan axe |
| `tests/screens.spec.ts` | Etiqueta `@screens`. Una clínica nueva con su administradora, un paciente inventado y tres citas: abre cada pantalla de la aplicación a 1440×900 y a 1366×768, la captura entera y la pasa por axe (accesibilidad). También recorre la agenda solo con el teclado, hasta la ficha y de vuelta, y mueve una cita con el teclado, el ratón, el formulario y el dedo (táctil emulado en Chromium). Por último, cambia el estado de una cita, la recupera de «No presentada» como caso especial y cancela otra. Con una cita en sala comprueba que no se puede dar de baja al paciente, y después lo da de baja con citas futuras y una pasada sin cerrar. Las citas se dan por la API, con la sesión del navegador, a horas fijas de hoy (`support/agenda.ts`). Ver [Capturas de pantalla y accesibilidad](#capturas-de-pantalla-y-accesibilidad) |
| `tests/guide.spec.ts`, `tests/guide-first-steps.spec.ts` | Etiqueta `@guia`. Sigue los pasos de las páginas de la [guía de uso](../docs/guia/README.md) y compara sus capturas. Ver [Capturas de la guía de uso](#capturas-de-la-guía-de-uso) |
| `tests/help-panel.spec.ts` | Uno de sus tests lleva la etiqueta `@screens`. El panel de Ayuda junto a las pantallas y encima de ellas: lo escrito se conserva al abrirlo, girar la tablet y cerrarlo, el foco, la agenda de día y de semana con menos ancho, y una versión nueva |
| `tests/topbar.spec.ts` | Etiqueta `@screens`. Los iconos y los textos de la barra superior comparten su línea central, con una clínica, con varias y con un nombre largo, que se corta con puntos suspensivos, a 1440, 1024, 768, 390 y 360 px. Nada se solapa ni se sale de la barra, tampoco entre esos anchos, y donde solo queda el icono, el nombre completo se ve al pulsarlo |
| `tests/help.spec.ts` | Uno de sus tests lleva la etiqueta `@screens`. La Ayuda (`/ayuda`) sin sesión: buscador, teclado, tablet y móvil con axe, reintentos sin conexión o con una versión nueva, e impresión |
| `support/guide-report.spec.ts` | El aviso de la CI con las capturas de la guía desactualizadas. No usa navegador |
| `support/totp.spec.ts` | El cálculo del OTP (vectores de la RFC 6238) y la espera al siguiente periodo. No usa navegador |

## Ejecutarlos

Hace falta Docker con Compose y `bash` (en Windows, Git Bash). No hace falta Node ni instalar nada en el PC: el navegador corre en un contenedor.

```bash
bash infra/e2e/stack.sh up      # construye las imágenes y levanta el stack (varios minutos la primera vez)
bash infra/e2e/stack.sh test    # ejecuta todos los tests
bash infra/e2e/stack.sh down    # borra los contenedores, los volúmenes y los secretos generados
```

- **No interfiere con el desarrollo local**: usa otro proyecto de Compose (`dentasoft-e2e`) y no publica ningún puerto.
- **Un solo test**: `bash infra/e2e/stack.sh test tests/smoke.spec.ts`. Los argumentos van a `playwright test`.
- **Tras cambiar el backend o el frontend**: `down` y `up`, para reconstruir sus imágenes. Tras cambiar solo los tests basta con `test`.
- **El informe** queda en `e2e/playwright-report/index.html`. Las trazas de los tests fallidos, en `e2e/test-results/`: se abren en <https://trace.playwright.dev> o con `npx playwright show-trace <fichero>`.
- **Logs del stack**: `bash infra/e2e/stack.sh logs`.

## Capturas de pantalla y accesibilidad

`tests/screens.spec.ts` (etiqueta `@screens`) abre todas las pantallas que existen (inicio, selector de clínica, las tres vistas de la agenda, una cita abierta, su formulario para moverla, una cita que no se ha podido mover, las preguntas al cambiar su estado y un caso especial con su motivo, la baja de un paciente con citas y su reactivación, los pacientes que ya estaban de baja con citas futuras (con respuestas simuladas, porque una baja ya las anula), listado, alta y ficha de pacientes con su pestaña de documentos, las secciones de Configuración de la administradora y la de plataforma) a **1440×900** y a **1366×768**. En cada una espera a que esté lista (su encabezado, sus datos y ningún indicador de carga), la captura entera y la pasa por [axe](https://github.com/dequelabs/axe-core-npm/tree/develop/packages/playwright) (`@axe-core/playwright`, MPL-2.0, solo en estos tests).

```bash
bash infra/e2e/stack.sh test --grep @screens      # solo las capturas
bash infra/e2e/stack.sh test                      # todo, capturas incluidas (es lo que hace la CI)
```

- **Dónde quedan**: `e2e/test-results/screens/<resolución>/<pantalla>.png`, y al lado `<pantalla>.axe.json` con todo lo que axe encontró. `stack.sh test` las copia fuera del contenedor con el resto de `test-results`, también cuando un test falla. Se borran en la siguiente ejecución.
- **En la CI** el job `e2e` las sube como el artefacto `screens` (7 días), aunque los tests fallen. Si falla algo, el informe y las trazas van aparte, en `playwright-report`.
- **Capturas enteras**: una pantalla que se desplaza dentro del marco se captura completa. El viewport crece a su altura solo para la captura (el ancho es el de la resolución) y vuelve a la resolución después; axe se ejecuta antes, a la resolución exacta.
- **Solo desde esta pila, con datos inventados**: las capturas salen de una clínica, unas personas y un paciente que el propio test crea con dominios `.test`. No hagas capturas para el plan, el PR o la documentación desde el entorno local ni desde ningún otro con datos reales.
- **Política de axe**: se ejecutan todas las reglas por defecto (incluidas las de buenas prácticas: un `h1` por página, orden de encabezados, regiones con nombre). Todo hallazgo se guarda (JSON junto a la captura, adjunto al test y anotación en el informe), pero **solo falla el test una violación de impacto `critical` o `serious`**. Hoy no hay ninguna de esas dos, y sí `moderate`: `region` (la marca, el botón de la clínica y el usuario de la barra superior, fuera de una región con nombre) y `landmark-unique` (dos `nav` sin nombre distinto en Configuración). Las `moderate` y `minor` se muestran sin bloquear: las pantallas actuales no se hicieron con axe y las rehacen M00-T17..T20 sobre el sistema de maquetación. Cuando una pantalla quede sin ellas, se puede endurecer aquí.
- Todas las pantallas se visitan aunque una falle: los hallazgos se acumulan y el test falla al final con la lista completa.

## Capturas de la guía de uso

Los `tests/guide*.spec.ts` corren en su propio proyecto de Playwright (`guide`): doble resolución, una ventana donde cabe un formulario entero, reloj de 24 horas y una fuente parecida a la de una clínica. Las decisiones están en el [ADR 0045](../docs/adr/0045-capturas-y-comprobaciones-de-la-guia.md).

```bash
bash infra/e2e/stack.sh guia                      # escribe en docs/guia/capturas las nuevas y las que se ven distintas
bash infra/e2e/stack.sh test --project guide      # solo las compara, como la CI
```

- **`guia` solo escribe si el test termina bien.** Una captura que se ve igual no se toca.
- **`test` nunca las escribe.** Si una se ve distinta, el test pasa y deja en `e2e/test-results/guia/` la imagen nueva y `capturas-desactualizadas.html`, con las dos. Si falta una captura, o no existe lo que hay que marcar, falla.
- **Una captura nueva**: `capture('<paso>', <lo que se pulsa>, <qué más tiene que verse>…)` en el recorrido de la página. Los datos tienen que ser siempre los mismos: ni la fecha de hoy ni nombres al azar.

## Reglas al escribir tests

- **Sin esperas fijas** (`waitForTimeout`): se espera a una condición, con `expect(...)` o `expect.poll(...)`.
- **Los certificados se comprueban**: nada de `ignoreHTTPSErrors`. Chromium confía solo en la CA del proxy del stack, y Node (las peticiones de un test con `page.request`) también, por `NODE_EXTRA_CA_CERTS`.
- **Un código de OTP por periodo**: se pide siempre a `Authenticator.code()` (`support/totp.ts`), que espera al siguiente periodo si el secreto ya dio un código en este.
- **Cada intento crea sus datos**, con `attemptId()`: un reintento no se encuentra con lo que dejó el anterior.
- **Como mucho un reintento, solo en la CI.** Un test que pasa al reintentar queda marcado como *flaky* en el log y en las anotaciones del job: hay que arreglarlo, no subir los reintentos.
- **Selectores**: en la aplicación, roles y textos de `es.json`, y el nombre del control (`formcontrolname`) en los formularios. En Keycloak, los `id` de sus páginas (`support/keycloak.ts`).

## Tipos y dependencias

`pnpm install` y `pnpm typecheck` en esta carpeta sirven para el editor. La imagen de los tests también comprueba los tipos al construirse.
