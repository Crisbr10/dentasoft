---
version: alpha
name: Dentasoft
description: Sistema de diseño de Dentasoft, aplicación de gestión para clínicas dentales. Sobrio, profesional y denso en información; sin adornos ni animaciones.
colors:
  primary: "#0F766E"
  primary-hover: "#115E59"
  primary-subtle: "#F0FDFA"
  on-primary: "#FFFFFF"
  text: "#0F172A"
  text-secondary: "#475569"
  text-disabled: "#94A3B8"
  surface: "#FFFFFF"
  background: "#F8FAFC"
  surface-muted: "#F1F5F9"
  border: "#CBD5E1"
  border-subtle: "#E2E8F0"
  focus: "#0F766E"
  success: "#15803D"
  success-subtle: "#F0FDF4"
  warning: "#B45309"
  warning-subtle: "#FFFBEB"
  error: "#B91C1C"
  error-subtle: "#FEF2F2"
  info: "#1D4ED8"
  info-subtle: "#EFF6FF"
typography:
  page-title:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 20px
    fontWeight: 600
    lineHeight: 1.3
  section-title:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 1.4
  subsection-title:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 14px
    fontWeight: 600
    lineHeight: 1.4
  body:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 14px
    fontWeight: 400
    lineHeight: 1.5
  body-small:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 13px
    fontWeight: 400
    lineHeight: 1.45
  label:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 13px
    fontWeight: 500
    lineHeight: 1.3
  caption:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 12px
    fontWeight: 400
    lineHeight: 1.4
  data:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 14px
    fontWeight: 400
    lineHeight: 1.4
    fontFeature: "\"tnum\" 1"
  reading-title:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 24px
    fontWeight: 600
    lineHeight: 1.3
  reading-section-title:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 20px
    fontWeight: 600
    lineHeight: 1.4
  reading-subsection-title:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 1.4
  reading-body:
    fontFamily: "system-ui, -apple-system, Segoe UI, Roboto, Helvetica Neue, Arial, sans-serif"
    fontSize: 16px
    fontWeight: 400
    lineHeight: 1.5
rounded:
  none: 0px
  sm: 4px
  md: 6px
spacing:
  "1": 4px
  "2": 8px
  "3": 12px
  "4": 16px
  "6": 24px
  "8": 32px
components:
  button-primary:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.on-primary}"
    typography: "{typography.label}"
    rounded: "{rounded.sm}"
    height: 36px
    padding: 0 16px
  button-primary-hover:
    backgroundColor: "{colors.primary-hover}"
    textColor: "{colors.on-primary}"
    typography: "{typography.label}"
    rounded: "{rounded.sm}"
    height: 36px
    padding: 0 16px
  button-disabled:
    textColor: "{colors.text-disabled}"
    typography: "{typography.label}"
    rounded: "{rounded.sm}"
    height: 36px
    padding: 0 16px
  button-secondary:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.primary}"
    typography: "{typography.label}"
    rounded: "{rounded.sm}"
    height: 36px
    padding: 0 16px
  button-danger:
    backgroundColor: "{colors.error}"
    textColor: "{colors.on-primary}"
    typography: "{typography.label}"
    rounded: "{rounded.sm}"
    height: 36px
    padding: 0 16px
  link:
    textColor: "{colors.primary}"
  link-hover:
    textColor: "{colors.primary-hover}"
  input:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.text}"
    typography: "{typography.body}"
    rounded: "{rounded.sm}"
    height: 40px
  input-outline:
    backgroundColor: "{colors.border}"
    height: 1px
  focus-ring:
    backgroundColor: "{colors.focus}"
    size: 2px
  divider:
    backgroundColor: "{colors.border-subtle}"
    height: 1px
  panel:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.text}"
    rounded: "{rounded.md}"
    padding: 24px
  dialog:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.text}"
    rounded: "{rounded.md}"
    padding: 24px
  table-row:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.text}"
    typography: "{typography.data}"
    height: 40px
  table-header:
    backgroundColor: "{colors.surface-muted}"
    textColor: "{colors.text-secondary}"
    typography: "{typography.label}"
    height: 40px
  badge:
    backgroundColor: "{colors.surface-muted}"
    textColor: "{colors.text-secondary}"
    typography: "{typography.caption}"
    rounded: "{rounded.sm}"
    padding: 2px 8px
  alert-success:
    backgroundColor: "{colors.success-subtle}"
    textColor: "{colors.success}"
    typography: "{typography.body}"
    rounded: "{rounded.sm}"
    padding: 12px 16px
  alert-warning:
    backgroundColor: "{colors.warning-subtle}"
    textColor: "{colors.warning}"
    typography: "{typography.body}"
    rounded: "{rounded.sm}"
    padding: 12px 16px
  alert-error:
    backgroundColor: "{colors.error-subtle}"
    textColor: "{colors.error}"
    typography: "{typography.body}"
    rounded: "{rounded.sm}"
    padding: 12px 16px
  alert-info:
    backgroundColor: "{colors.info-subtle}"
    textColor: "{colors.info}"
    typography: "{typography.body}"
    rounded: "{rounded.sm}"
    padding: 12px 16px
  sidebar:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.text}"
    width: 256px
  sidebar-collapsed:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.text}"
    width: 56px
  topbar:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.text}"
    height: 48px
  help-panel:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.text}"
    typography: "{typography.body}"
    width: 360px
  page-wide:
    width: 1280px
  page-form:
    width: 960px
  page-reading:
    width: 720px
  nav-item-active:
    backgroundColor: "{colors.primary-subtle}"
    textColor: "{colors.primary}"
    typography: "{typography.label}"
  page:
    backgroundColor: "{colors.background}"
    textColor: "{colors.text}"
---

# Dentasoft · Sistema de diseño

Este fichero es la fuente de verdad de la interfaz de Dentasoft. Los tokens del bloque YAML son los valores normativos; el texto explica cuándo y cómo usarlos. Se aplica a todo el frontend (`frontend/`), con Angular Material y CDK (ADR 0008). La app de firma en tablet (`mobile/`) lo usará como referencia de colores y tipografía, no de componentes.

## Overview

Dentasoft es una herramienta de trabajo para clínicas dentales: recepción, odontólogos, higienistas, facturación y administración la usan durante horas cada día. El diseño es **enterprise y profesional**: sobrio, legible, denso en información y predecible. Se parece más a una aplicación de gestión seria que a una web de marketing.

Principios:

- **Claridad antes que estilo.** Cada elemento visual tiene que ayudar a leer o a actuar. Nada decorativo.
- **Calma.** Fondos claros y neutros, un solo color de marca usado con moderación y ningún efecto llamativo.
- **Densidad razonable.** Mucha información por pantalla sin agobiar: tablas compactas, formularios en columnas y espaciado en múltiplos de 4 px.
- **Consistencia.** La misma acción se ve y se comporta igual en todas las pantallas.
- **Accesible por defecto.** Contraste WCAG AA como mínimo, foco siempre visible y todo usable con teclado.

## Colors

- **`primary` (#0F766E)**, un verde azulado oscuro, sobrio y asociado a la salud. Se usa para la acción principal de cada vista, los enlaces, el elemento activo del menú y el foco. No se usa para fondos grandes ni para decorar.
- **`primary-hover`** al pasar el ratón por un botón primario; **`primary-subtle`** para la fila o el elemento seleccionado.
- **Neutros (escala slate):** `text` para el texto principal, `text-secondary` para etiquetas, ayudas y metadatos, `text-disabled` solo para lo deshabilitado. `background` es el fondo de la página; `surface` el de paneles, tablas y diálogos; `surface-muted` el de cabeceras de tabla y zonas de solo lectura. Los bordes usan `border` (campos, paneles) y `border-subtle` (separadores de filas).
- **Estados:** `success`, `warning`, `error` e `info`, cada uno con su variante `-subtle` para el fondo de avisos. `error` también es el color de las acciones destructivas.
- **Un estado nunca se comunica solo con color**: siempre va acompañado de un texto o un icono («Suspendida», «Pendiente», «Inactivo»).
- **Colores de agenda:** los colores de profesionales y gabinetes los elige la clínica (`#RRGGBB`). Se muestran como una franja o un punto junto al nombre, nunca como fondo de un bloque con texto encima, para no depender del contraste del color elegido.
- **Solo tema claro** por ahora. No se definen colores oscuros hasta que haya un tema oscuro.
- En el código no se escriben colores a mano: se usan las variables de Material (`--mat-sys-*`) y las propias (`--ds-*`) que salen de estos tokens.

## Typography

- **Fuentes del sistema** (`system-ui`, Segoe UI en Windows, San Francisco en Mac e iPad). No se carga ninguna fuente externa: la CSP no lo permite y no hace falta.
- Tamaño base **14 px**, pensado para pantallas de escritorio y de trabajo diario.
- Jerarquía corta: `page-title` (20 px) para el título de la pantalla, una vez por pantalla; `section-title` (16 px) para bloques; `subsection-title` (14 px semibold) dentro de un bloque; `body` para el texto; `body-small` y `caption` para ayudas y metadatos; `label` para etiquetas de campos, cabeceras de tabla y botones.
- **Texto de lectura** (`reading-*`): solo en una guía de la Ayuda, que se lee y no se trabaja con ella. Texto y subapartados a 16 px, apartados a 20 px y título a 24 px. Lo pone `app-help-layout`, también a los componentes de dentro. El panel de ayuda, que está al lado del trabajo, sigue en 14 px.
- **Números con cifras tabulares** (`data`): importes, fechas, horas y códigos en tablas, para que las columnas se alineen.
- Solo dos pesos: 400 y 600 (500 para etiquetas). Nada de cursivas para destacar, ni texto en mayúsculas sostenidas salvo siglas.
- Los botones y las etiquetas van en **tipo frase** («Guardar cambios»), no en mayúsculas.

## Layout

- **Retícula de 4 px**: todo margen y espaciado sale de la escala `spacing` (4, 8, 12, 16, 24, 32 px), a través de las variables `--ds-space-*`.
- **Estructura de la app y anchos de contenido:** los fija la sección «Maquetación», que es obligatoria.
- **Espaciado típico:** 24 px de relleno en paneles, 16 px entre campos, 8 px entre botones, 32 px entre secciones.
- **Formularios:** etiquetas visibles siempre (no solo marcadores de posición), un campo por fila en pantallas estrechas y acciones al final, alineadas a la derecha, con la acción principal la última.
- **Tablas:** el patrón principal para listar datos. Columnas alineadas a la izquierda salvo números, que van a la derecha. En pantallas estrechas, cada fila pasa a mostrar sus celdas con etiqueta, sin desplazamiento horizontal oculto.
- **Diseño adaptable:** escritorio primero; debe funcionar en tablet (iPad en horizontal) y seguir siendo usable en móvil.

## Maquetación

**Obligatoria.** Toda pantalla se monta con los componentes de `frontend/src/app/shared/layout` y es de uno de los seis tipos de página de abajo. Una pantalla no define anchos, cabeceras, barras de acciones ni avisos propios. Esta sección solo fija la distribución y la estructura: colores, tipografía y formas siguen siendo los del resto de este fichero.

### Marco

- **Barra superior** (`topbar`, 48 px):
  - A la izquierda, la marca y el selector de clínica: un botón con su nombre. Si el usuario tiene varias clínicas, el botón permite cambiar de clínica; si solo tiene una, lleva a `/clinica`.
  - En el centro, un buscador global de pacientes, con el atajo Ctrl+K. Busca desde 3 caracteres, tras unos 300 ms sin escribir, y cancela la petición anterior. El texto buscado nunca va en la URL de la pantalla, y cada búsqueda queda en la auditoría.
  - A la derecha, el botón «Ayuda» y un menú de usuario con su nombre, preferencias y salir. El menú empieza por el nombre completo.
  - Lo que cabe depende del ancho de la barra, no del dispositivo (`@container topbar`, que no cuenta sus 24 px de márgenes):
    - Con menos de 1000 px de barra, los nombres de la clínica y del usuario se acortan con puntos suspensivos, para dejar sitio al buscador.
    - Con menos de 768 px se quita la marca, «Ayuda» se queda en su icono y los botones pasan a medir 40 px.
    - Con menos de 640 px, la clínica y el usuario se quedan también en su icono. El nombre completo sigue en su `aria-label` y se ve al pulsarlos: en el menú o, con una sola clínica, en `/clinica`.
  - Las partes de la barra nunca se solapan, se tocan ni se salen de ella.
- **Menú lateral** (`sidebar`, 256 px): las entradas se agrupan en «Clínica», «Gestión» y «Administración», y un grupo sin entradas visibles no se muestra. Se pliega a una barra de iconos (`sidebar-collapsed`, 56 px), con el nombre de cada entrada en su tooltip y en su `aria-label`.
- **Panel de ayuda** (`help-panel`, 360 px, [diseño aprobado](docs/guia/diseno.md)): lo abre «Ayuda», a la derecha y debajo de la barra superior. Abrirlo, cerrarlo o cambiar el ancho de la ventana no vuelve a crear la pantalla.
  - Desde 1024 px va **al lado** del contenido, que se sigue usando. Por debajo de 1280 px, el menú lateral se pliega mientras está abierto, sin cambiar lo que eligió el usuario.
  - Entre 600 y 1023 px va **encima**, con el fondo atenuado y fuera del alcance del teclado y del lector de pantalla. Se cierra con su botón, con Escape o tocando fuera.
  - Por debajo de 600 px ocupa toda la pantalla.
  - Nunca recarga la página: puede haber algo a medias. Sus enlaces se abren en otra pestaña.

### Anchos de contenido

Solo hay cuatro, siempre centrados. Ninguno más:

| Ancho | Valor | Para |
| --- | --- | --- |
| Completo | todo el ancho disponible | listados y agenda |
| Amplio | 1280 px (`page-wide`) | fichas |
| Formulario | 960 px (`page-form`) | formularios, «Inicio» y portada de la Ayuda |
| Lectura | 720 px (`page-reading`) | una guía de la Ayuda, para que las líneas no sean demasiado largas |

Se eligen con la variante de ancho de `app-page`; el de lectura lo pone `app-help-layout`. Los ficheros de `features/` no escriben `max-width`, `max-inline-size` (salvo `100%`) ni anchos fijos: `frontend/scripts/design-rules.test.mjs` lo comprueba.

### Tipos de página

- **Inicio** (`/`, M00-T29), con `app-page width="form"`. Enseña una sola de estas dos cosas, nunca una y luego la otra: mientras no se sabe cuál toca, dice «Cargando…».
  - **Puesta en marcha**, para Administración mientras falte algo: la lista de puntos en orden, cada uno con su estado (icono y texto, nunca solo el color) y el enlace a donde se hace. Solo el primero pendiente lleva el botón principal y el fondo `primary-subtle`.
  - **Accesos directos**, para los demás: una rejilla de tarjetas con icono, título y una línea de texto. Toda la tarjeta es un enlace. «Dar cita» va la primera, con los colores de `button-primary`.
- **Listado:**
  - Cabecera: título, número de resultados y acción principal a la derecha.
  - Barra con un solo buscador y filtros compactos en línea.
  - Tabla a todo el ancho, con la fila entera pulsable, cabecera fija y paginación.
- **Ficha:**
  - Migas de pan.
  - Cabecera: título, datos clave en una línea, etiquetas de estado, acción principal y menú «Más».
  - Franja de alertas.
  - Pestañas.
  - Contenido en dos columnas si la ficha tiene al menos 960 px para ella (una ventana de 1280 px con el menú desplegado): la principal ocupa 2/3 y el resumen 1/3.
  - Los datos de lectura van en una rejilla de 2 o 3 columnas.
- **Formulario:**
  - Rejilla de 12 columnas, con cada campo según su contenido:
    - pequeño, 3/12: código postal, fechas, números;
    - mediano, 6/12: nombre, teléfono, email;
    - ancho, 12/12: dirección, notas.
  - Secciones con título.
  - Barra de acciones fija abajo, con Cancelar y Guardar a la derecha.
- **Ajustes:**
  - Subnavegación de secciones a la izquierda y contenido a la derecha (`app-settings-layout`, dentro de `app-page width="wide"`).
  - Cada sección tiene varios bloques independientes, cada uno con su Guardar: la barra de acciones de cada bloque no es fija (`app-form-actions`, con `app-action-bar [sticky]="false"`).
  - El Guardar de un bloque siempre se puede pulsar: ver «Botones que no se pueden usar».
  - «Descartar cambios» solo aparece cuando hay cambios.
  - Si algún bloque tiene cambios sin guardar, salir de la página o cambiar de sección pide confirmación.
- **Ayuda** (`/ayuda`, [diseño aprobado](docs/guia/diseno.md)):
  - Marco propio (`app-help-frame`), porque se abre sin sesión: la marca y «Ayuda», el buscador de guías en el centro y «Volver a Dentasoft». Ctrl+K va a ese buscador, y el primer Tab ofrece «Saltar al contenido».
  - Portada: el buscador grande sobre fondo blanco, y debajo los apartados en una rejilla de tarjetas.
  - Página (`app-help-layout`): el menú de guías, la guía y «En esta página». Con menos de 1200 px se quita la tercera columna; con menos de 960 px, el menú pasa a un botón que abre un diálogo.
  - Se desplaza la página entera, no una caja, para que se imprima completa. En papel solo queda la guía.

**Botones que no se pueden usar** (M00-T28, M00-T30):

- Si basta con rellenar o corregir algo, el botón **se puede pulsar**. Al pulsarlo no se envía nada: se marcan todos los errores, cada uno con su texto, un aviso dice «Revisa los campos marcados.» y el foco va al primero. En los bloques de ajustes lo hace `app-form-actions`; la pantalla no comprueba la validez ni mueve el foco por su cuenta.
  - Un error que es de varios campos a la vez (un tramo que cierra antes de abrir) los marca con `invalidWith`, y el campo al que se va lleva `data-form-error` mientras dura.
- Si no hay cambios que guardar, también se puede pulsar, y lo dice al lado: «No hay cambios que guardar.».
- Si lo que falta es elegir en una tabla, el botón también se puede pulsar. Solo dice qué falta («Elige al menos un paciente para destruirlo.»), con `app-failure-message` debajo: no marca a nadie, no abre la confirmación y no envía nada. El aviso se va en cuanto se elige a alguien.
  - El foco se queda en el botón. Nunca va a una casilla: el siguiente Espacio elegiría a alguien sin querer.
  - Si no se puede elegir nada, el botón y «Seleccionar todos» están desactivados y remiten al mismo motivo. Cada fila dice el suyo, con la fecha si se sabe.
- Mientras se envía, está desactivado y no envía dos veces. Conserva el foco (`disabledInteractive`).
- Si rellenar un campo no lo arregla (un máximo alcanzado, un permiso, la clínica en solo lectura), está desactivado con **el motivo escrito al lado**, unido con `aria-describedby`, y se llega a él con el teclado (`disabledInteractive`). Quien no puede usar nunca la acción no ve el botón.
- `frontend/scripts/design-rules.test.mjs` falla si una pantalla vuelve a desactivar un botón por otra causa. Lo que está desactivado con su motivo al lado va en su lista `WITH_REASON`.

**Salir con algo sin guardar** (alta y ficha de paciente; en ajustes, solo la pregunta por los cambios sin guardar):

- La pregunta nombra los apartados con cambios, nunca lo escrito. Quien se queda vuelve al apartado con cambios. También nombra el apartado donde un guardado falló sin que el usuario lo viera.
- Si hay un guardado en curso, se espera a su resultado. Se puede salir sin esperar: si luego falla, un aviso en el marco lo dice en cualquier pantalla, sin nombres ni datos clínicos, hasta que se cierra o se abre esa ficha desde él. Al cerrar sesión ese aviso no puede llegar, y el diálogo lo dice.
- Cambiar de clínica y cerrar sesión también preguntan. Una sesión que caduca no pregunta ni espera.
- Cambiar de pestaña no pregunta, porque no descarta nada.

### Componentes

| Componente | Uso |
| --- | --- |
| `app-page` | Contenedor de la pantalla, con su variante de ancho (`full`, `wide`, `form`) |
| `app-page-header` | El h1 de la página, sus datos clave, etiquetas y acciones |
| `app-list-toolbar` | El buscador y los filtros de un listado |
| `app-form-grid` | La rejilla de 12 columnas; cada campo, con `[span]="s|m|l|full"` (3, 6, 9 y 12 de 12) |
| `app-form-section` | Una sección con título dentro de un formulario |
| `app-action-bar` | La barra de acciones fija abajo, con Cancelar y Guardar a la derecha; en los bloques de una página de ajustes, no fija (`[sticky]="false"`) |
| `app-detail-grid` | Los datos de lectura de una ficha, en 2 o 3 columnas |
| `app-settings-layout` | Las dos columnas de una página de ajustes: el menú de secciones y la sección abierta |
| `app-split-layout` | Las dos columnas de una ficha (2/3 y 1/3, con 960 px o más de espacio propio) |
| `app-help-frame` | El marco de la Ayuda, en lugar del de la aplicación |
| `app-help-layout` | Las tres columnas de una página de la Ayuda |
| `app-empty-state` | Una lista o sección sin datos |
| `app-alert` | Avisos y errores: `role="status"` para los avisos y `role="alert"` para los errores, con el fondo `-subtle` de su estado y su icono decorativo (`info`, `warning`, `error` y `check-circle` para el éxito), fuera de la región que se anuncia. Con `[live]="false"`, un aviso que es parte del texto y no se anuncia |

### Espaciado y pantallas estrechas

- El espaciado sale solo de los tokens que ya existen (`--ds-space-*`).
- En pantallas estrechas, la rejilla pasa de 12 a 6 columnas, y después a 1, y el menú lateral se oculta.

### Accesibilidad

- Un h1 por página, que pone `app-page-header`, y encabezados en orden lógico, sin saltos.
- Regiones con nombre: navegación, buscador, contenido principal y barras de acciones.
- Todo se puede usar con el teclado, con el foco siempre visible.

## Elevation & Depth

- La separación se hace con **bordes y fondos**, no con sombras. Paneles y tablas: borde `border-subtle` de 1 px sobre `surface`.
- **Sombras solo para lo que flota sobre la página**: diálogos, menús desplegables, autocompletados y avisos temporales. Una sombra suave y única; nada de sombras de colores ni capas apiladas.
- Sin degradados, transparencias decorativas ni efectos de cristal.

## Shapes

- **Esquinas casi rectas.** Botones, campos, insignias y chips: `rounded.sm` (**4 px**). Paneles, tarjetas, diálogos y menús: `rounded.md` (**6 px**). Tablas y barras: `rounded.none`.
- **Prohibido el óvalo o la «píldora»**: ningún botón, chip ni campo con radio mayor que 6 px ni con forma de cápsula. Angular Material 3 trae los botones en forma de píldora por defecto; en este proyecto **se sobrescribe siempre** a 4 px (ver «Components»).
- Lo único circular: avatares y puntos de estado o de color de agenda.
- Bordes de 1 px. El foco se marca con un anillo de 2 px en `focus`, separado 2 px del elemento.

## Motion & Micro-interaction

- **Sin animaciones decorativas.** No hay transiciones de entrada, rebotes, deslizamientos, parallax, esqueletos animados ni efectos al hacer scroll.
- **Sin efecto «ripple»** de Material en botones, menús ni listas: se desactiva de forma global.
- Lo único permitido es un cambio suave de **color, fondo u opacidad** en `hover` y `focus`: 150 ms, `ease-out`, sin retardo (`--ds-motion-standard`). El formato de `DESIGN.md` no tiene una sección de tokens para el movimiento, así que este valor se define aquí y en `_tokens.scss`. Nunca se animan tamaño, posición ni transformaciones.
- Los diálogos y menús aparecen sin animación o con un fundido mínimo.
- Con `prefers-reduced-motion: reduce`, ninguna transición.
- Para indicar carga: una barra de progreso fina o un indicador pequeño junto a la acción; nunca bloquear toda la pantalla salvo que la acción lo exija.

## Voice & Content Strategy

- Español de España, tono **profesional, claro y cercano** sin coloquialismos. Se trata de usted solo en documentos para pacientes; en la aplicación, de tú impersonal y frases directas.
- Botones con verbo y objeto: «Guardar cambios», «Invitar usuario», «Desactivar gabinete». Nada de «Aceptar» o «OK» cuando se puede decir qué pasa.
- Mensajes de error que dicen qué ha pasado y qué hacer, sin culpar ni dar detalles técnicos: «El nombre ya existe en otro gabinete activo».
- Confirmación antes de acciones destructivas o difíciles de deshacer, nombrando lo que se va a hacer y sobre qué.
- Términos del sector correctos: «área clínica» (no «especialidad»), numeración dental FDI, «paciente», «cita», «gabinete», «presupuesto».
- Todos los textos van en `es.json` (Transloco). Fechas, horas e importes con el formato de `es-ES` y la zona horaria de la clínica.

## Components

Todos los componentes son de Angular Material y CDK, ajustados con estos tokens. No se usan otras librerías de componentes.

- **Botones:**
  - `button-primary` = `mat-flat-button` en `primary`. **Uno por vista o por formulario**, para la acción principal.
  - `button-secondary` = `mat-stroked-button` para las acciones secundarias; `mat-button` (texto) para acciones terciarias o en tablas.
  - `button-danger` para acciones destructivas, normalmente dentro de un diálogo de confirmación.
  - Altura 36 px, esquinas de 4 px, texto en tipo frase. Botones de icono solo con un `aria-label` traducido y un tooltip.
- **Enlaces de texto (`link`):** en `primary` y siempre subrayados, para que no dependan solo del color. Uno visitado se ve igual. Al pasar por encima, `primary-hover`; con el foco, el anillo de 2 px. Los dos colores tienen al menos 4,5:1 sobre todos los fondos de la aplicación, también los de los avisos. Los pone una regla global de `styles.scss`: una pantalla no da color a sus enlaces. La página actual de las migas de pan no parece un enlace: en `text`, semibold y sin subrayar.
- **Campos (`input`):** `mat-form-field` con `appearance="outline"`, 40 px de alto y esquinas de 4 px. Etiqueta siempre visible, ayuda debajo con `mat-hint` y error debajo con `mat-error`. Los campos obligatorios se marcan.
- **Selección:** `mat-select` para listas cortas (hasta unas 10 opciones), autocompletado para listas largas, botones de opción para 2–4 opciones excluyentes. Un cambio en una selección no envía el formulario solo.
- **Tablas:** `mat-table` con `table-header` en `surface-muted` y filas (`table-row`) de 40 px separadas por `border-subtle`; sin filas alternas de color. Paginación con `mat-paginator`, ordenación en las cabeceras y la acción de la fila a la derecha.
- **Paneles (`panel`):** fondo `surface`, borde `border-subtle`, esquinas de 6 px y 24 px de relleno, con un `section-title` arriba.
- **Diálogos (`dialog`):** `mat-dialog` con esquinas de 6 px, título, contenido y acciones a la derecha. Para confirmar, editar elementos sueltos o formularios cortos; nunca para pantallas completas.
- **Insignias y estados (`badge`):** etiqueta rectangular de 4 px con texto, en el color `-subtle` del estado y el texto en su color fuerte.
- **Avisos:** en línea dentro del formulario o la sección con fondo `-subtle` del estado y su texto; `mat-snack-bar` solo para confirmar acciones ya hechas («Gabinete guardado»), sin animación de entrada.
- **Navegación:** barra lateral (`sidebar`) con el elemento activo marcado con `primary-subtle` y una franja de 3 px en `primary` a la izquierda.
- **Rejilla de agenda (`app-time-grid`):** columnas con la cabecera en `surface-muted` y líneas de hora en `border-subtle`. Cada elemento es un bloque `surface` con borde `border`, esquinas de 4 px y una franja de 4 px a la izquierda con el color elegido; nunca mide menos de 24 px de alto. Si no caben dos líneas (40 px o menos), el detalle va tras el título en una sola, recortada con puntos suspensivos. Los atenuados llevan fondo `surface-muted`, texto `text-secondary` y borde discontinuo. Al mover uno, se queda en su sitio con fondo `primary-subtle`, y un recuadro `primary` con la hora marca el destino. Si no se puede guardar donde se ha dejado, sigue dibujado allí con «Sin guardar» al principio del detalle, y un aviso encima de los filtros dice por qué y ofrece elegir otro sitio o dejarlo donde estaba.
- **Color por estado en la agenda:** programada `info`, confirmada `primary`, en sala `warning`, en curso `success`, finalizada `text-secondary`, no presentada `error` y cancelada `text-disabled`, solo en la franja. El nombre del estado va en el detalle de la cita y en su texto accesible; si no cabe en un hueco corto y estrecho, se lee al abrirla. Las no presentadas y las canceladas van atenuadas; las canceladas, además, ocultas tras un filtro que dice cuántas hay.
- **Cita abierta:** sus datos, su marca de caso especial (motivo, quién y cuándo) si la tiene, y «Cambiar estado» con un `button-secondary` por cada estado al que puede pasar ahora; los que no valen no se muestran. Cancelarla abre una confirmación, cuyo botón de volver es «No cancelarla» y no «Cancelar».
- **Iconos:** los SVG del registro del proyecto (`core/icons`), de trazo sencillo, a 20 px. No se cargan fuentes de iconos externas.

Aplicación en Angular Material (obligatorio):

- En `styles.scss`, sobrescribir la forma de las esquinas del tema (`corner-extra-small` a `corner-large` a 4–6 px, y `corner-full` a 4 px) y la de los botones (`mat.button-overrides` con todos los `*-container-shape` a 4 px), además de chips, botones de icono y menús.
- Desactivar el ripple globalmente (`MAT_RIPPLE_GLOBAL_OPTIONS` con `disabled: true`) y las animaciones de Material si la versión lo permite.
- Densidad del tema en `-1`.
- Los valores salen de las variables `--ds-*` de `frontend/src/styles/_tokens.scss`, que reflejan estos tokens. Si cambia un token aquí, se cambia allí en el mismo PR.

## Do's and Don'ts

**Sí:**
- Usar los tokens y las variables (`--mat-sys-*`, `--ds-*`); nunca colores, tamaños ni radios escritos a mano.
- Una acción principal por vista; el resto, secundarias.
- Etiquetas visibles, ayudas cortas y errores junto al campo.
- Estados con texto además de color.
- Foco visible y todo usable con teclado.
- Tablas para listar datos, con cifras tabulares en números, fechas y horas.

**No:**
- Botones, chips o campos en forma de píldora u óvalo, ni radios mayores de 6 px.
- Animaciones, transiciones de movimiento, ripple, rebotes, efectos de scroll o esqueletos animados.
- Sombras en paneles y tarjetas, degradados, transparencias decorativas o efectos de cristal.
- Fondos de color intenso en zonas grandes, ilustraciones o emojis en la interfaz.
- Texto en mayúsculas sostenidas, cursivas para destacar o más de dos pesos de letra.
- Iconos sin texto ni `aria-label`, o fuentes e iconos cargados desde otro dominio.
- Mostrar un dato clínico o personal en un aviso temporal, un título de pestaña o un tooltip.
