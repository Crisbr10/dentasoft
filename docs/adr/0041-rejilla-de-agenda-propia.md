# 0041 — Rejilla de agenda propia con Angular CDK

Fecha: 2026-12-23 · Estado: aceptada

## Contexto

La agenda (M06-T05) necesita un día con una columna por profesional o por gabinete, la semana de un profesional, mover citas arrastrando y uso completo con teclado y lector de pantalla. Angular Material no trae calendario de agenda, y ADR 0008 no permite mezclar otras librerías de componentes. M06-T04 comparó cuatro opciones y probó las tres que no tienen coste.

## Decisión

**La agenda se construye con una rejilla propia sobre Angular CDK**, que ya es una dependencia del proyecto. No se añade ninguna otra.

- **Componente genérico en `frontend/src/app/shared`**: recibe columnas y elementos, y emite qué elemento se quiere mover y adónde. No conoce las citas ni llama a la API. Tiene sus propios tests.
- **La agenda de M06-T05 usa ese componente** y pone lo que es de las citas: datos, permisos, avisos y errores.
- **Alcance del MVP**, tres vistas:
  - día por profesional;
  - día por gabinete, con una columna «Sin gabinete», porque el gabinete de una cita es opcional (ADR 0038);
  - semana de un profesional.
- **Obligatorio en M06-T05**:
  - acción «Mover cita…» con formulario, como alternativa al arrastre (WCAG 2.2, criterio 2.5.7);
  - movimiento con teclado, con anuncios para lector de pantalla;
  - desplazamiento automático al arrastrar;
  - uso táctil en iPad;
  - cambios de hora (ADR 0040).

## Comparativa

Datos consultados el 2026-12-23. Los precios son los de la web de FullCalendar.

| | FullCalendar Premium | FullCalendar estándar 7.2.0 | angular-calendar 0.32.2 | Rejilla propia con CDK |
| --- | --- | --- | --- | --- |
| Licencia y coste | Comercial: 480 USD (1 desarrollador), 720 USD (2) | MIT, gratis | MIT, gratis | MIT, ya instalado |
| Mantenimiento | Activo: 7.2.0 del 2026-12-16 | Igual | Débil: 6 commits en 12 meses, última versión en abril de 2026 | CDK, del equipo de Angular; la rejilla, nuestra |
| Angular 22 | Declara 16–22 | Declara 16–22; probado | Declara 20.2 o posterior; probado | Probado |
| Columnas por profesional o gabinete | Sí | No | Copiando unas 510 líneas de su demo | Sí |
| Encaje con Material y `DESIGN.md` | Tema propio que hay que adaptar | Tema propio que hay que adaptar | Hay que rehacer estilos y plantillas | Usa los tokens del proyecto |
| Mover con teclado | No documentado; petición abierta | No | No | Sí |
| Esfuerzo relativo | Bajo, más el teclado | No cubre la vista principal | Medio, más el teclado | Medio |

### Licencia de FullCalendar Premium

- Incluye las vistas por recursos y de línea de tiempo, la impresión adaptada y un año de versiones y soporte por email.
- El contrato permite usarla en aplicaciones web alojadas por el titular, también de pago (cláusulas 3 y 4).
- La renovación tiene un 50 % de descuento antes de caducar y un 25 % después. Sin renovar, se conservan para siempre las versiones publicadas hasta la fecha de caducidad (365 días, cláusula 6), pero no las siguientes: la aplicación podría quedarse sin una versión compatible con un Angular posterior.
- No se puede transferir: habría que comprarla a nombre de la empresa.
- Las licencias gratuitas (AGPLv3 y no comercial) no sirven para un SaaS de código cerrado.

## Prueba técnica

Se hizo fuera del repositorio, con datos inventados: un día con 4 profesionales y 3 gabinetes (28 citas), la semana de un profesional y las mismas vistas con 200 citas. Premium no se probó, porque tiene coste.

Condiciones: Chromium 1254 sin ventana, 1280 × 800, compilación de producción y la CSP del proyecto. Los tiempos son la mediana de 5 cargas en un PC de desarrollo: sirven para comparar, no como valores absolutos.

| 200 citas | FullCalendar estándar | angular-calendar | Rejilla propia |
| --- | --- | --- | --- |
| Carga del día | 61 ms | 147 ms | 45 ms |
| Carga del día, CPU 4 veces más lenta | 362 ms | 553 ms | 258 ms |
| Arrastre, percentil 95 por fotograma, CPU 4 veces más lenta | 168 ms | 60 ms | 21 ms |
| Elementos en la página | 1507 | 1775 | 1045 |
| Tamaño añadido (gzip) | 103 kB | 48 kB | 24 kB |
| Fallos de axe (WCAG A y AA), con el estilo de serie | Contraste y tamaño de pulsación | Contraste y roles ARIA | Ninguno |
| Mover una cita solo con teclado | No | No | Sí |

- El tamaño es la diferencia con una aplicación Angular vacía. En la rejilla propia es un máximo: la aplicación ya carga parte del CDK.
- Ninguna opción incumplió la CSP.
- El contraste de las dos librerías se puede corregir con estilos propios.
- FullCalendar estándar muestra juntas las citas simultáneas, sin decir de quién son, y no deja cambiar de profesional arrastrando. Cuatro calendarios en paralelo lo permiten, pero repiten las horas y son cuatro calendarios distintos para un lector de pantalla.

**Caso real validado**: la rejilla propia muestra el día con los 4 profesionales y con los 3 gabinetes más «Sin gabinete», mueve una cita a otra columna y otra hora con el ratón y con el teclado, y coloca en paralelo las citas que se solapan.

**Sin probar**: un lector de pantalla real, el uso táctil en un iPad, el desplazamiento automático al arrastrar y los cambios de hora. Por eso son criterios de M06-T05.

### Lo aprendido para M06-T05

- El CDK no mueve elementos con el teclado: lo hace la rejilla, con `LiveAnnouncer` para los anuncios.
- El navegador lanza un `click` al soltar un elemento arrastrado: hay que ignorarlo para no abrir la cita.
- El nombre accesible de una cita empieza por su texto visible y sigue con el resto oculto; con un `aria-label` distinto falla WCAG 2.5.3.
- Una sola parada de tabulación para todas las citas y flechas para moverse entre ellas: con 200 citas, una parada por cita no es usable.

## Consecuencias

- Sin coste, claves ni renovaciones, y sin depender de que un tercero admita cada versión de Angular.
- El aspecto sigue `DESIGN.md` sin adaptar un tema ajeno.
- A cambio, mantenemos nosotros las posiciones y los solapes, el arrastre, el teclado y sus anuncios, el desplazamiento automático, el uso táctil y los cambios de hora, con sus tests.
- Cada vista nueva (mes, lista, línea de tiempo) es trabajo propio.

## Cuándo reconsiderar FullCalendar Premium

Si hiciera falta una **línea de tiempo** (recursos en filas y tiempo en horizontal) o **impresión avanzada** de la agenda. Entonces:

- se vuelven a comprobar el precio, el contrato y la versión de Angular admitida;
- se comprueba si ya mueve citas con el teclado ([fullcalendar#2535](https://github.com/fullcalendar/fullcalendar/issues/2535), abierta desde 2015 y prevista para la v9): si no, hay que construirlo aparte;
- se escribe un ADR nuevo, porque sería una excepción a ADR 0008.

Como la rejilla es un componente genérico separado de las citas, cambiarla no obliga a rehacer la lógica de la agenda.

## Alternativas descartadas

- **FullCalendar Premium**: coste y renovación anual para recibir versiones, y no resuelve el movimiento con teclado.
- **FullCalendar estándar**: no tiene columnas por profesional ni por gabinete, que es la vista principal de recepción.
- **angular-calendar**: poco mantenimiento, y las columnas exigen copiar y mantener su demo, que no compila con TypeScript estricto. La [propuesta de vista por recursos](https://github.com/mattlewis92/angular-calendar/pull/1797) sigue sin respuesta y los pone en filas. Además instala `@scarf/scarf`, que recoge estadísticas de instalación.

## Fuentes

- FullCalendar: [precios](https://fullcalendar.io/pricing), [licencias](https://fullcalendar.io/license), [contrato comercial](https://fullcalendar.io/commercial-license) y [accesibilidad](https://fullcalendar.io/docs/accessibility).
- angular-calendar: [repositorio](https://github.com/mattlewis92/angular-calendar).
