# 0040 — Disponibilidad y búsqueda de huecos

Fecha: 2026-12-20 · Estado: aceptada · Actualizada: 2026-12-24 (recepción gestiona los bloqueos, M06-T07)

## Contexto

Para dar citas hace falta saber cuándo trabaja cada profesional, qué periodos están cerrados (festivos, vacaciones, formación) y qué huecos quedan libres (M06-T03). La clínica trabaja en hora local con cambios de hora: en marzo una hora no existe y en octubre otra ocurre dos veces. Las citas, en cambio, son instantes (`timestamptz`, ADR 0037).

## Decisión

### Horarios semanales en hora local

`practitioner_schedule` (V031) guarda franjas de cada profesional: día de la semana, inicio y fin en `time` (hora de reloj de la clínica, como su horario de apertura) y una vigencia de días (`valid_from`, `valid_to` opcional, ambos incluidos).

- Una franja debe caber en el horario de apertura de la clínica ese día.
- La base de datos impide dos franjas solapadas del mismo profesional y día cuyas vigencias se cruzan (restricción de exclusión `practitioner_schedule_overlap_excl`, con `btree_gist`). Dos franjas contiguas (09:00–14:00 y 14:00–18:00) no se solapan.
- Se dan de baja con borrado lógico (`deleted_at`); la restricción solo mira las vigentes.

### Bloqueos como instantes

`availability_block` cierra un periodo de un profesional (`PRACTITIONER`), de un gabinete (`ROOM`) o de toda la clínica (`CLINIC`), con un motivo (`HOLIDAY`, `VACATION`, `TRAINING`, `OTHER`).

- Inicio y fin son instantes (`timestamptz`), igual que las citas: un día entero va de medianoche a medianoche en la zona de la clínica y lo calcula el cliente. Un bloqueo dura como mucho 366 días.
- **Un bloqueo no cancela ninguna cita.** La respuesta de crearlo o cambiarlo incluye las citas que pisa, solo con identificadores y horas, para que alguien las mueva.
  - Esa lista no incluye las citas de pacientes bloqueados (M04-T08): están ocultas a propósito y nombrarlas revelaría su existencia. Siguen ocupando su hueco en la búsqueda.
- Borrado lógico, como los horarios.

### Cambios de hora

Los horarios están en hora de reloj; los huecos son pares de instantes. El cálculo convierte cada límite en un instante con estas reglas:

1. **Ningún hueco empieza en la hora que no existe** (marzo, de 02:00 a 03:00 en Madrid).
2. Un límite que cae en esa hora es el instante del cambio: una franja que empieza a las 02:30 empieza a las 03:00.
3. **En la hora que se repite** (octubre), el inicio de una franja es su primera aparición y el fin la última: la franja dura lo que marca el reloj.
   Por eso dos franjas que rodean esa hora (hasta las 02:20 y desde las 02:40) se solapan en tiempo real: se unen antes de buscar, y ningún instante se ofrece dos veces.
4. Las duraciones son minutos reales. Un hueco de 01:30 a 03:00 el día de marzo dura 30 minutos; una cita de 02:30 (+02:00) a 02:30 (+01:00) en octubre ocupa la hora real entre medias.
5. En la hora que se repite hay dos huecos por cada hora de reloj, uno con cada desfase. Por eso los huecos se devuelven con el desfase de la clínica (`2030-10-27T02:00:00+01:00`).

### Rejilla

Los huecos empiezan en múltiplos del paso de la clínica contados desde la medianoche local: `clinic_settings.slot_step_minutes`, 15 por defecto, y solo 5, 10, 15, 20, 30 o 60. Todos dividen una hora y los desfases cambian en horas enteras, así que la rejilla no se descoloca con el cambio de hora.

La tarde empieza en `clinic_settings.afternoon_starts_at` (14:00 por defecto): es el único sitio donde se define el límite entre mañana y tarde.

### Búsqueda

`GET /api/v1/clinic/available-slots`:

- Días `from` y `to`, ambos incluidos, como mucho 31. Duración de 5 minutos a 12 horas.
- Profesional opcional; sin él, solo los profesionales activos. Gabinete opcional: si se indica, también tiene que estar libre y sin bloquear.
- Franja `MORNING` o `AFTERNOON`, u horas concretas (`fromTime`, `toTime`), nunca las dos cosas. El hueco entero cabe en la franja.
- Nunca huecos en el pasado.
- Página de 1 a 100 huecos, con el total. Más de 100 es un 400.

Un hueco está libre solo si el horario del profesional y el de apertura lo cubren y no se solapa con nada:

- Ninguna cita que conserve su hueco, **incluidos los casos especiales**: la búsqueda nunca propone un solape. Las citas `CANCELLED` y `NO_SHOW` no ocupan.
- Las citas de pacientes bloqueados (M04-T08), que las entidades ocultan, sí cuentan, porque la base de datos las sigue viendo al dar una cita.
- Ningún bloqueo del profesional ni de la clínica y, si se pidió gabinete, ninguno de ese gabinete.

**Rendimiento**: una sola consulta nativa lee las citas y los bloqueos del periodo, otra los horarios vigentes y otra los ajustes; el resto se calcula en memoria. El límite de 31 días acota el trabajo. Un test cubre un mes entero con cuatro profesionales.

### La búsqueda orienta, no reserva

Entre buscar y dar la cita otra persona puede ocupar el hueco. Dar la cita vuelve a comprobar los solapes y puede responder 409 (`appointment-practitioner-busy`, `appointment-room-busy`).

**Dar o mover una cita no comprueba horarios ni bloqueos.** Una urgencia fuera de horario o sobre un bloqueo tiene que poder darse: la pantalla de la agenda avisará y pedirá confirmación (M06-T05), sin bloqueo en el backend.

### Permisos y auditoría

- **Horario semanal**: `ADMIN_CLINICA` gestiona el de todos. `RECEPCION` lo ve, pero no lo cambia.
- **Bloqueos**: `ADMIN_CLINICA` y `RECEPCION` gestionan todos: de profesional, de gabinete y de clínica, incluidos los festivos. Hasta M06-T07 los de otros eran solo de `ADMIN_CLINICA`; recepción es quien lleva la agenda del día y mueve las citas que pisa un bloqueo.
- Odontólogos e higienistas gestionan solo su horario y sus bloqueos: los de su ficha de profesional vinculada a su usuario. Nunca los de gabinete ni los de clínica.
- `FACTURACION` no ve los horarios ni los bloqueos.
- Busca huecos quien trabaja con la agenda: administración, odontología, higiene y recepción.
- Horarios y bloqueos llevan `@AuditedEntity` (`PRACTITIONER_SCHEDULE`, `AVAILABILITY_BLOCK`); no contienen datos personales.

## Consecuencias

- La agenda puede tener citas fuera de horario o sobre bloqueos. Es intencionado y la pantalla lo señala.
- Un horario que se cambia no mueve citas: solo cambia los huecos que se ofrecen.
- Un periodo de más de 31 días exige varias búsquedas.
- Los bloqueos de un día entero dependen de que el cliente calcule bien la medianoche local; un día con cambio de hora dura 23 o 25 horas.
