# Guía de uso de Dentasoft

Explica **cómo se usa** Dentasoft a quien trabaja con él: recepción, odontólogos, higienistas, facturación y administración de la clínica. No explica cómo está construido: eso está en los [ADR](../adr/README.md), en el [plan](../plan/README.md) y en [`operaciones/`](../operaciones/).

Estos ficheros son la única fuente: la Ayuda de la aplicación (M00-T25) los muestra tal cual. Su diseño está aprobado: ver [`diseno.md`](diseno.md).

## Cuándo se escribe

- **En cada tarea**: si cambia lo que el usuario ve o hace, el mismo PR crea o actualiza su página. Si no lo cambia, el PR dice «No afecta a la guía» y por qué.
- **Al terminar un módulo**: se siguen sus páginas paso a paso en el entorno de pruebas, como si no se conociera la aplicación, y se corrige lo que no coincida.
- **Antes de la primera clínica**: alguien ajeno al proyecto hace las tareas principales solo con la guía (M13-T07).

## Cómo se escribe

- Una página por tarea del usuario («Dar una cita»), no por pantalla ni por tarea del plan. Se parte de [`_plantilla.md`](_plantilla.md).
- Para alguien que sabe de su trabajo, no de informática. Frases cortas, de tú como en la aplicación, con los nombres **exactos** que se ven en pantalla entre comillas («Dar cita»).
- Cada página es de un solo tipo ([Diátaxis](https://diataxis.fr/)) y no los mezcla: el **recorrido** enseña desde cero («Poner en marcha la clínica»), la **guía** da los pasos para hacer algo y la **consulta rápida** da un dato sin explicarlo. El porqué va en un párrafo corto dentro de la guía.
- Cada página lleva en la cabecera las palabras con las que la buscaría quien no conoce su nombre: «vacaciones» en los bloqueos, «anular» en cancelar una cita.
- Los pasos van numerados, con una acción en cada uno, y dicen qué se ve al terminar.
- Cada página dice **quién puede hacerlo**, con el nombre del rol que muestra la aplicación, nunca su código.
- Explica también lo que sorprende: qué no se puede deshacer, qué se avisa y a quién, y qué significa cada mensaje de error habitual.
- Solo lo que ya existe. Nada de «próximamente».
- Nunca se nombran clases, endpoints, tablas, tareas ni issues.
- Las capturas salen de los tests e2e, con datos inventados. Nunca se hacen a mano ni con datos reales.
- La guía no es asesoramiento legal ni clínico: explica qué hace la aplicación, no qué debe decidir la clínica.

## Índice

Una página sin enlace está pendiente, y la tarea que la escribe está al lado. Una pantalla nueva añade aquí su página.

| Apartado | Página | Pantallas | Tarea |
| --- | --- | --- | --- |
| Primeros pasos | Aceptar la invitación y entrar | `/clinica` | M00-T22 |
| Primeros pasos | Moverse por Dentasoft: menú, buscador y cambio de clínica | `/`, `/clinica`, `/configuracion` | M00-T22 |
| Primeros pasos | Poner en marcha la clínica: por dónde empezar | — | M00-T22 |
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
| Consulta rápida | Permisos de cada rol | `/configuracion/sin-acceso` | M00-T22 |
| Consulta rápida | Estados de una cita | `/agenda` | M00-T24 |
| Consulta rápida | Avisos y qué significan | — | M00-T24 |
| Plataforma | Dar de alta una clínica e invitar a su administrador | `/configuracion/plataforma` | M00-T26 |
| Plataforma | Corregir los datos fiscales y suspender una clínica | `/configuracion/plataforma` | M00-T26 |
