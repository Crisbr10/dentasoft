# Guía de uso de Dentasoft

Explica **cómo se usa** Dentasoft a quien trabaja con él: recepción, odontólogos, higienistas, facturación y administración de la clínica. No explica cómo está construido: eso está en los [ADR](../adr/README.md), en el [plan](../plan/README.md) y en [`operaciones/`](../operaciones/).

Estos ficheros son la única fuente: la Ayuda de la aplicación, en `/ayuda`, los muestra tal cual, y se abre también sin sesión. Su diseño está aprobado: ver [`diseno.md`](diseno.md).

## Cuándo se escribe

- **En cada tarea**: si cambia lo que el usuario ve o hace, el mismo PR crea o actualiza su página. Si no lo cambia, el PR dice «No afecta a la guía» y por qué.
- **Al terminar un módulo**: se siguen sus páginas paso a paso en el entorno de pruebas, como si no se conociera la aplicación, y se corrige lo que no coincida.
- **Antes de la primera clínica**: alguien ajeno al proyecto hace las tareas principales solo con la guía (M13-T07).

## Cómo se escribe

- Una página por tarea del usuario («Dar una cita»), no por pantalla ni por tarea del plan. Se parte de [`_plantilla.md`](_plantilla.md).
- Para alguien que sabe de su trabajo, no de informática. Frases cortas, de tú como en la aplicación, con los nombres **exactos** que se ven en pantalla entre comillas («Dar cita»). Las comillas « » son solo para eso: un ejemplo o una palabra que se quiere destacar va en *cursiva*.
- Cada página es de un solo tipo ([Diátaxis](https://diataxis.fr/)) y no los mezcla: el **recorrido** enseña desde cero («Poner en marcha la clínica»), la **guía** da los pasos para hacer algo y la **consulta rápida** da un dato sin explicarlo. El porqué va en un párrafo corto dentro de la guía.
- Cada página lleva en la cabecera las palabras con las que la buscaría quien no conoce su nombre: «vacaciones» en los bloqueos, «anular» en cancelar una cita.
- Los pasos van numerados, con una acción en cada uno, y dicen qué se ve al terminar.
- Cada página dice **quién puede hacerlo**, con el nombre del rol que muestra la aplicación, nunca su código.
- Explica también lo que sorprende: qué no se puede deshacer, qué se avisa y a quién, y qué significa cada mensaje de error habitual.
- Solo lo que ya existe. Nada de «próximamente».
- Nunca se nombran clases, endpoints, tablas, tareas ni issues.
- Las capturas salen de los tests e2e, con datos inventados. Nunca se hacen a mano ni con datos reales. Ver [Capturas](#capturas).
- Los pasos se escriben siguiéndolos en la aplicación, no leyendo el código.
- La guía no es asesoramiento legal ni clínico: explica qué hace la aplicación, no qué debe decidir la clínica.

## Capturas

Están en `capturas/<página>/<paso>.png`. Solo las escribe este comando, que sigue los pasos de las páginas en la aplicación ([`guide.spec.ts`](../../e2e/tests/guide.spec.ts) y [`guide-first-steps.spec.ts`](../../e2e/tests/guide-first-steps.spec.ts)):

```bash
bash infra/e2e/stack.sh up      # si la pila no está levantada, o si ha cambiado la aplicación (antes, down)
bash infra/e2e/stack.sh guia    # escribe las capturas nuevas y las que se ven distintas
```

- Enseñan la zona del paso con algo alrededor, para reconocer la pantalla, y **marcan lo que hay que pulsar**. El texto del paso también lo dice.
- **Texto alternativo**: dice qué se ve y qué está marcado. «Marcado» o «marcada» tiene que aparecer.
- **Cuándo se rehacen**: en el mismo PR que cambia la pantalla, y todas las del módulo al cerrarlo. Si una se queda vieja, la CI avisa en su resumen con la página, el paso y la imagen nueva, sin bloquear el PR.

Por qué es así: [ADR 0045](../adr/0045-capturas-y-comprobaciones-de-la-guia.md).

## Cómo llega a la aplicación

Al compilar el frontend, `node scripts/guide/build.mjs` convierte las páginas escritas en datos que la Ayuda dibuja. Una página pendiente no aparece en ningún sitio. Para verla mientras se escribe: `pnpm guide:build` en `frontend/`, con `pnpm start` en marcha.

- **Lo que admite una página**: títulos `##` y `###`, párrafos, listas, listas numeradas desde el 1, tablas, capturas solas en su párrafo, enlaces, **negrita**, *cursiva* y `código`. Cualquier otra cosa (HTML, citas, casillas, líneas horizontales…) hace fallar la conversión, con el fichero y la línea.
- **Los enlaces** solo van a otra página ya escrita, a un apartado o a una dirección `https://`.
- **`principal`**, opcional en la cabecera, dice en qué pantallas abre esta página el botón «Ayuda». Cada una tiene que estar en sus «Pantallas» del índice, y solo una página puede ser la principal de una pantalla. El panel enseña su apartado «Pasos», así que tiene que haberlo, con una lista numerada.
- **«Conviene saber»** se ve como información destacada, con el fondo y el icono azules: el naranja es para lo que puede causar un problema. Y cada fila de **«Si algo no sale»**, como una pregunta que se despliega. Por eso esos títulos se escriben siempre igual.
- **`actualizada`**, en la cabecera, es el día en que alguien comprobó la página en la aplicación. Se cambia al repasarla, no al corregir una falta.
- **Lo que se destaca en la portada** (`USUAL_GUIDES`, en `help-home.ts`) se amplía al escribir cada guía habitual.

Por qué es así: [ADR 0046](../adr/0046-ayuda-dentro-de-la-aplicacion.md).

## Qué se comprueba

`frontend/scripts/guide` compara la guía con el código, con `pnpm test` y en la CI. Falla si:

- una pantalla (una ruta o una sección de Configuración) no está en la columna «Pantallas» del índice;
- una página sigue pendiente y su tarea ya está hecha;
- la cabecera, el título o las pantallas de una página no son los del índice;
- una página no empieza «**Quién puede hacerlo**» con la lista de roles y un punto, o nombra un rol que no existe. Lo que haya que matizar va después de ese punto. Vale «Todos los roles»;
- un enlace o una imagen no está escrito como `[texto](destino)`;
- un enlace no lleva a otra página de la guía, o a uno de sus apartados. Una dirección `https://` se admite, pero no se comprueba si funciona;
- una captura no existe, no se usa, pesa más de 100 kB o no tiene su texto alternativo;
- algo entre comillas, o en la primera columna de «Si algo no sale», no es un texto completo de la pantalla. El punto final no cuenta, y donde la aplicación pone un dato va un ejemplo con números o el dato en cursiva: «Mostrar canceladas (3)», «No hay huecos hasta el *día*».

**«Permisos de cada rol»** se compara además con el backend, en [`GuidePermissionsTests`](../../backend/src/test/java/app/dentasoft/GuidePermissionsTests.java): evalúa cada `@PreAuthorize` con cada rol y falla si una celda dice otra cosa, con el permiso, la fila y la página en el mensaje. También falla si aparece un permiso que no está en ninguna fila. Las reglas escritas dentro de un método tienen su propio caso, y lo que no se puede comparar está en una lista de ese test, con su motivo. Las frases de la página no se comparan: solo las celdas.

**Lo que no ve**: un botón que desaparece de una pantalla pero cuyo texto sigue en otra, como «Guardar». Solo lo detecta `guide.spec.ts`, y solo en los pasos que recorre. Al cambiar una pantalla, hay que releer su página.

## Índice

Una página sin enlace está pendiente, y la tarea que la escribe está al lado. Una pantalla nueva se añade a la fila de la página que la explica, o con una fila nueva. Las redirecciones no son pantallas.

| Apartado | Página | Pantallas | Tarea |
| --- | --- | --- | --- |
| Primeros pasos | [Aceptar la invitación y entrar](aceptar-la-invitacion.md) | `/clinica` | M00-T22 |
| Primeros pasos | [Moverse por Dentasoft: menú, buscador, Ayuda y cambio de clínica](moverse-por-dentasoft.md) | `/`, `/clinica`, `/configuracion`, `/ayuda`, `/ayuda/:guia` | M00-T22 |
| Primeros pasos | [Poner en marcha la clínica: por dónde empezar](poner-en-marcha.md) | `/` | M00-T22 |
| Configuración | Datos, logo, horario y gabinetes de la clínica | `/configuracion/clinica` | M00-T22 |
| Configuración | Usuarios y roles | `/configuracion/usuarios` | M00-T22 |
| Configuración | Profesionales | `/configuracion/profesionales` | M00-T22 |
| Configuración | Horarios semanales, festivos y bloqueos | `/configuracion/agenda` | M00-T22 |
| Configuración | Privacidad y RGPD | `/configuracion/privacidad` | M00-T22 |
| Configuración | Registro de auditoría | `/configuracion/seguridad` | M00-T22 |
| Configuración | Preferencias personales | `/configuracion/preferencias` | M00-T22 |
| Pacientes | Buscar un paciente | `/pacientes` | M00-T23 |
| Pacientes | Dar de alta y corregir los datos de un paciente | `/pacientes/nuevo`, `/pacientes/:id` | M00-T23 |
| Pacientes | Antecedentes y alergias | `/pacientes/:id` | M00-T23 |
| Pacientes | Consentimientos de comunicación | `/pacientes/:id` | M00-T23 |
| Pacientes | Documentos y radiografías | `/pacientes/:id` | M00-T23 |
| Pacientes | Dar de baja y reactivar, también con citas pendientes | `/pacientes/:id` | M00-T23 |
| Pacientes | Conservación, retención legal, exportación y supresión de los datos | `/pacientes/:id` | M00-T23 |
| Agenda | Ver la agenda: día, semana y gabinetes | `/agenda` | M00-T24 |
| Agenda | [Dar una cita y buscar un hueco](dar-una-cita.md) | `/agenda`, `/agenda/nueva` | M00-T21 |
| Agenda | Mover, cancelar y cambiar el estado de una cita | `/agenda` | M00-T24 |
| Agenda | Casos especiales: dos citas a la misma hora | `/agenda`, `/agenda/nueva` | M00-T24 |
| Consulta rápida | [Permisos de cada rol](permisos-de-cada-rol.md) | `/configuracion/sin-acceso` | M00-T22 |
| Consulta rápida | Estados de una cita | `/agenda` | M00-T24 |
| Consulta rápida | Avisos y qué significan | — | M00-T24 |
| Plataforma | Dar de alta una clínica e invitar a su administrador | `/configuracion/plataforma` | M00-T26 |
| Plataforma | Corregir los datos fiscales y suspender una clínica | `/configuracion/plataforma` | M00-T26 |
