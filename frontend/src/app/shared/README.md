# Compartido

Componentes, directivas y pipes reutilizables entre módulos funcionales. Sin estado de negocio.

## Maquetación (`layout/`)

Los componentes con los que se monta toda pantalla. Las reglas están en la sección «Maquetación» de `DESIGN.md`: una pantalla no define anchos, cabeceras, barras de acciones ni avisos propios. Todos son standalone, `OnPush` y con signals, y sus textos salen de `layout.page` en `es.json`. Los títulos y las claves de traducción se pasan enlazados, por ejemplo `[labelKey]="'…'"`, porque el lint de i18n no admite atributos con texto fijo. Las variantes (`width`, `span`, `kind`, `level` y `columns`) se pueden escribir tal cual, como `span="m"`, porque el lint sabe que no son texto (`eslint.config.js`).

| Componente         | Entradas                                                                          | Contenido proyectado                                                                                                                                                                                        |
| ------------------ | --------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `app-page`         | `width`: `'full'` (por defecto), `'wide'` (1280 px) o `'form'` (960 px)           | La pantalla. Es el único sitio que usa los anchos                                                                                                                                                           |
| `app-page-header`  | `title` (obligatorio, ya traducido), `count` (número de resultados de un listado) | `[pageBreadcrumbs]` (migas de pan), `[pageTags]` (etiquetas de estado), `[pageMeta]` (datos clave en una línea), `[pageActions]` (acción principal la última, y el menú «Más»). Es el único que pinta el h1 |
| `app-list-toolbar` | `labelKey` (nombre de la región; «Buscar y filtrar»)                              | `[toolbarSearch]` (un solo buscador), `[toolbarFilters]` (filtros en línea)                                                                                                                                 |
| `app-form-grid`    |                                                                                   | Campos con `span="s" \| "m" \| "l" \| "full"` (directiva `FormSpan`: 3, 6, 9 y 12 de 12). La rejilla pasa de 12 a 6 y a 1 columna según su propio ancho                                                     |
| `app-form-section` | `title` (obligatorio), `level`: `2` (por defecto), `3` o `4`                      | El contenido de la sección. Es una región nombrada por su encabezado                                                                                                                                        |
| `app-action-bar`   | `labelKey` («Acciones del formulario»)                                            | Los botones en orden de lectura (Cancelar, y Guardar el último). Se queda fija abajo                                                                                                                        |
| `app-detail-grid`  | `columns`: `2` (por defecto) o `3`                                                | `<div app-detail-item [labelKey]="…">valor</div>` (`DetailItem`), una por dato. Es una lista de descripción (`dl`)                                                                                          |
| `app-split-layout` | `asideLabelKey` («Resumen»)                                                       | `[splitMain]` (2/3) y `[splitAside]` (1/3, una región complementaria). Dos columnas con 960 px o más de espacio propio                                                                                      |
| `app-empty-state`  | `messageKey` (obligatorio)                                                        | La acción opcional («Añadir paciente»)                                                                                                                                                                      |
| `app-alert`        | `kind`: `'info'` (por defecto), `'success'`, `'warning'` o `'error'`; `title`     | El texto. `role="status"` salvo en `'error'`, que es `role="alert"`; sin texto no deja caja                                                                                                                 |

## Cambios sin guardar (`forms/unsaved-changes.ts`)

La ruta de la página lleva `providers: [UnsavedChanges]` y `canDeactivate: [unsavedChangesGuard]`, y su componente, `'(window:beforeunload)'` con `warnBeforeUnload`. Lo demás se registra solo:

- `app-form-actions` cuenta los cambios de su formulario, y nada más. Los que no lo usan llaman a `trackUnsaved(form)` al crearse.
- Para que salir espere a la respuesta de un guardado, y avise si falla después, el guardado pasa por la función que devuelve `trackUnsaved()`, también en los formularios con `app-form-actions`. Hoy lo hacen el alta y la ficha de paciente; las páginas de ajustes, no.
- `[appUnsavedSection]` da nombre a un apartado (una pestaña) para la pregunta, y `(sectionReveal)` lo muestra si el usuario se queda.
- Lo que sale de la página sin pasar por el router (cambiar de clínica, cerrar sesión) pregunta con `PageExit.mayLeave()` (`core/leaving`). `PageExit` también guarda, solo en memoria, los guardados que fallaron después de salir.

## Rejilla de día o semana (`time-grid/`)

`app-time-grid` muestra elementos con hora de inicio y de fin en columnas, una por día, persona o gabinete, y deja moverlos (ADR 0041). No sabe qué son los elementos ni llama a la API: emite `moved` con el destino y **siempre dibuja los `items` que recibe**. La pantalla decide si los cambia al momento, y explica los errores.

```html
<app-time-grid
  [label]="título"
  [timeZone]="zona de la clínica"
  [columns]="columnas"
  [items]="elementos"
  (opened)="abrir($event)"
  (moved)="mover($event)"
/>
```

- **Horas**: los días de las columnas (`aaaa-mm-dd`) son de `timeZone`, nunca de la zona del navegador. `opensAt` y `closesAt` son minutos desde medianoche. Si un elemento queda fuera, la rejilla se amplía para que se vea.
- **Cambios de hora**: en marzo, la hora que no existe queda en gris y no se puede soltar nada en ella. En octubre, la que se repite sale dos veces, como «02:00 (1.ª)» y «02:00 (2.ª)». Un elemento movido conserva su duración real.
- **Teclado**: una sola parada de tabulación. Las flechas van de un elemento a otro, Intro abre y Espacio empieza a mover: flechas para la hora y la columna (con Mayúsculas, de hora en hora), Intro o Espacio confirma y Escape cancela. Cada paso se anuncia.
- **Ratón y táctil**: cerca del borde, la rejilla se desplaza sola. Con el dedo, deslizar desplaza, y mantenerlo sobre un elemento lo coge. Escape cancela un arrastre.
- `readonly` impide mover, y `fixed` lo impide en un solo elemento.
- Lo que significan `color` y `dimmed` se dice también en `detail`: nunca solo con el aspecto.
- La pantalla que la usa ofrece además un formulario para mover (WCAG 2.2, criterio 2.5.7), y puede fijar el alto con `--time-grid-block-size`.

## Formularios (`forms/`)

Un formulario se rellena con lo que manda el servidor con `loadForm(form, valores)`, nunca con `form.reset(valores)`: `scripts/design-rules.test.mjs` falla si una pantalla de `features/` llama a `reset(…)` o `resetForm(…)` con valores. Como `reset`, deja el formulario sin cambios, así que salir no pide confirmación. Además, un campo con valor que ya no es válido muestra su error al momento, sin esperar a que se toque; los campos vacíos, como los de un formulario nuevo, esperan a que se toquen o a Guardar. Si el formulario puede haberse enviado con Intro, se le pasa también su `FormGroupDirective`. `reset()` sin argumentos, que vacía el formulario, sigue permitido.

### Fechas (`forms/dates.ts`)

Todo componente con calendario (`MatDatepickerModule`) lleva `providers: [provideDates()]`: da el formato `dd/mm/aaaa` y los textos en español, también los que oye un lector de pantalla. `scripts/design-rules.test.mjs` falla si falta.

- **No vale ponerlo en `app.config.ts` ni en la ruta** (#231): `MatDatepickerModule` trae sus textos en inglés, que tapan los de la aplicación y los de la ruta, y un diálogo no ve lo que da la ruta y falla al abrirse. Además, en `app.config.ts` mete todo el calendario en el paquete inicial (ADR 0044).
- Los tests de una pantalla no lo añaden a `TestBed`: así comprueban que lo lleva el componente.
