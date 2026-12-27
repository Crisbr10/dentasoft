# 0038 — Casos especiales, estados y eventos de las citas

Fecha: 2026-12-17 · Estado: aceptada · Modifica a [0037](0037-citas-sin-solapes.md) · Modificada por la [0043](0043-baja-de-un-paciente-con-citas.md)

## Contexto

El [ADR 0037](0037-citas-sin-solapes.md) impide todo solape. En una clínica real hay dos casos que no encajan:

- Al dar la cita aún no se sabe en qué gabinete será.
- A veces el mismo profesional atiende a dos pacientes a la vez a propósito, por ejemplo mientras hace efecto una anestesia.

Además, las citas son lo primero que otros módulos necesitan saber (recordatorios, planes de tratamiento). Un evento perdido es un recordatorio que no se envía (ADR 0013).

## Decisión

### Gabinete opcional

`location_id` admite `NULL` (V028). Sin gabinete, la cita no choca con ninguna en ese aspecto, pero el profesional sigue ocupado.

### Caso especial

Una cita marcada como caso especial puede solaparse con otras de su profesional. **Nunca** con otra del mismo gabinete.

- Exige un motivo, que va cifrado. Guarda quién la marcó y cuándo; un `CHECK` pide los tres datos.
- La puede marcar cualquiera que pueda dar citas, también si no choca con nada.
- Moverla de hora, cambiar su duración o su profesional **quita la marca**, salvo que se confirme otra vez con motivo. Cambiar solo el gabinete la conserva.
- La base de datos audita cada marcado y desmarcado con un subtipo propio (`APPOINTMENT_SPECIAL_CASE_MARKED` y `APPOINTMENT_SPECIAL_CASE_CLEARED`), sin el motivo. También impide marcar en nombre de otro usuario.

### Quién comprueba cada solape

| Choque | Base de datos | Aplicación |
| --- | --- | --- |
| Mismo gabinete | Sí, siempre | Sí |
| Mismo profesional, ninguna marcada | Sí | Sí |
| Mismo profesional, la otra está marcada | No | **Sí: exige marcar también la nueva** |

La última fila solo la cubre `AppointmentWriter`. Dos medidas la protegen:

- **Bloqueos**: antes de comprobar nada, toma `pg_advisory_xact_lock` por clínica y profesional, y por clínica y gabinete, los de antes y los de después del cambio. Siempre en el orden de sus claves, para que dos cambios cruzados no se esperen el uno al otro. No bloquea ninguna fila: editar la ficha del profesional no espera.
- **`AppointmentWritesTests`** falla si otra clase crea, cambia o guarda una cita.

Un interbloqueo ya no se responde como «franja ocupada»: con un orden fijo sería un defecto, y debe verse como tal.

### Dos códigos de error

| Código del 409 | Significado | ¿Se puede marcar? |
| --- | --- | --- |
| `appointment-practitioner-busy` | El profesional ya tiene cita | Sí |
| `appointment-room-busy` | El gabinete está ocupado | No |

Si chocan los dos, responde el del gabinete: marcarla no lo resolvería. Ninguno dice nada de la otra cita. Sustituyen a `appointment-slot-taken`.

### Estados

| Desde | A |
| --- | --- |
| `SCHEDULED` | `CONFIRMED`, `ARRIVED`, `NO_SHOW`, `CANCELLED` |
| `CONFIRMED` | `ARRIVED`, `NO_SHOW`, `CANCELLED` |
| `ARRIVED` | `IN_PROGRESS`, `CANCELLED` |
| `IN_PROGRESS` | `FULFILLED` |
| `NO_SHOW` | `ARRIVED` |

- `FULFILLED` y `CANCELLED` son finales.
- `NO_SHOW` solo desde la hora de inicio: antes, liberaría un hueco futuro.
- `NO_SHOW` → `ARRIVED` es el paciente que llega tarde. Solo el mismo día de la cita, en la zona horaria de la clínica, y comprobando otra vez los solapes, porque su hueco quedó libre.
- Cada cambio deja una fila en `appointment_status_history`, que la aplicación no puede cambiar ni borrar.
- Se mueven las citas `SCHEDULED`, `CONFIRMED` y `ARRIVED`. El gabinete se puede asignar también en `IN_PROGRESS` y `NO_SHOW`.

### Eventos con registro

Las citas publican `AppointmentCreated`, `AppointmentMoved`, `AppointmentCancelled` y `AppointmentFulfilled`. Cambiar solo el gabinete no publica nada. `AppointmentCancelled` dice además si la anuló la agenda o la baja del paciente ([ADR 0043](0043-baja-de-un-paciente-con-citas.md)).

Se activa el registro de publicaciones de Spring Modulith (`spring-modulith-starter-jpa`), que guarda una fila por evento y listener en la misma transacción:

- **Limpieza**: `EventPublicationRetries` borra cada 5 minutos las publicaciones terminadas. No se usa `completion-mode: delete`, que las borra al momento, porque también borra las abandonadas: se perdería el único rastro de lo que no se hizo.
- **Reintentos**: `EventPublicationRetries` repite lo fallido cada 5 minutos, en una sola réplica, hasta 10 reintentos. Después queda como abandonada, y su fila no se borra. Lo que una réplica deja a medias al pararse cuenta como fallido a los 30 minutos.
- **Log**: Modulith escribe el mensaje de la excepción del listener a nivel `INFO`, así que su logger está en `WARN`. `SqlLoggingConfigurationTests` impide bajarlo.

### Excepción: `event_publication` no tiene `tenant_id`

Sus columnas las define la librería (V029), así que la tabla no lleva `tenant_id` ni Row Level Security. Es la única tabla de `public` así, además de la de Flyway. Se acepta con estas condiciones:

- **Un evento solo lleva identificadores**, nunca datos personales ni clínicos. `AppointmentEventsTests` lo comprueba en los tipos y en la fila guardada.
- `RowLevelSecurityGuardTests` fija sus columnas y sus permisos exactos. El rol de plataforma no tiene ninguno.
- Ningún endpoint la lee.

### Última asistencia

Una cita `FULFILLED` o `IN_PROGRESS` cuenta como última asistencia del paciente para su plazo de conservación (ADR 0029), con la fuente `APPOINTMENT_ATTENDED`. Las que nadie cerró también cuentan, porque dejarlas fuera adelantaría la fecha. `patients` declara la interfaz `PatientAttendances` y `scheduling` la implementa, para no crear un ciclo.

## Consecuencias

- La regla completa de solapes ya no está solo en la base de datos: toda escritura debe pasar por `AppointmentWriter`.
- Las escrituras de un mismo profesional o gabinete van una detrás de otra, aunque no choquen. Con el volumen de una clínica no se nota.
- **Un listener puede recibir un evento más de una vez**: debe poder repetirse sin daño.
- **Todo evento con un listener transaccional se guarda**, también los de documentos y logo. Un evento nuevo solo puede llevar identificadores.
- Una publicación se guarda solo si hay un listener. Las citas aún no tienen ninguno: llega con las notificaciones (M07).
- Las publicaciones abandonadas hay que buscarlas a mano: `SELECT event_type, listener_id, count(*) FROM event_publication WHERE status = 'ABANDONED' GROUP BY 1, 2`.

## Alternativas descartadas

- **`SELECT … FOR UPDATE` sobre el profesional y el gabinete**: haría esperar a quien edita su ficha.
- **Un disparador que compruebe el solape con las marcadas**: dos transacciones a la vez no se ven, así que necesitaría los mismos bloqueos.
- **Conservar la marca al mover**: el motivo se dio para otra hora.
- **Un registro de eventos propio con `tenant_id`**: rehacer la librería para una tabla que solo guarda identificadores un momento.
- **Archivar las publicaciones terminadas**: otra tabla que limpiar, sin uso previsto.
