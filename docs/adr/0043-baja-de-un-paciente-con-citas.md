# 0043 — La baja de un paciente anula sus citas futuras

Fecha: 2026-12-27 · Estado: aceptada · Modifica a [0029](0029-baja-conservacion-y-exportacion-de-pacientes.md) y [0038](0038-casos-especiales-y-eventos-de-citas.md)

## Contexto

El ADR 0029 decía que la baja «no toca nada más» que la ficha. Desde que hay agenda (M06), eso deja citas activas de pacientes de baja: ocupan su hueco y solo `ADMIN_CLINICA` ve de quién son. Además, dar una cita a la vez que se daba de baja al paciente dejaba una cita activa, porque ninguna de las dos operaciones esperaba a la otra.

## Decisión

**La baja avisa de las citas futuras del paciente y, al confirmar, las anula todas en la misma transacción**, cada una con su fila en `appointment_status_history` y su evento. Si algo falla, no se hace nada.

| Citas del paciente | Qué hace la baja |
| --- | --- |
| Futuras: `SCHEDULED` o `CONFIRMED` que no han terminado | Dice cuántas son y cuándo, y las anula |
| `ARRIVED` o `IN_PROGRESS`, de cualquier día | 409 `patient-appointment-under-way`: antes hay que terminarla o, si está en sala, anularla |
| Pasadas sin cerrar: `SCHEDULED` o `CONFIRMED` ya terminadas | Dice cuántas son y de cuándo, y las deja como están |
| Finalizadas, canceladas o no presentadas | Nada |

- **Solo se anula lo que el usuario ha visto.** El aviso (`GET /clinic/patients/{id}/pending-appointments`) da el identificador y la versión de cada cita, y la confirmación los devuelve. Si no coinciden con las citas futuras de ese momento, responde 409 `patient-appointments-changed`, no anula nada y la pantalla vuelve a avisar. Cuenta cualquier cambio, también el de gabinete. Una petición sin citas equivale a no haber visto ninguna.
- **Las pasadas sin cerrar se avisan por la conservación.** `AttendedAppointments` solo cuenta las finalizadas: si el paciente vino y nadie la cerró, el plazo vencería antes. Se pueden seguir cerrando con el paciente de baja.
- **La cita de un paciente de baja no se mueve** ni vuelve de `NO_SHOW` a `ARRIVED`: 409 `appointment-patient-deactivated`. Sí se puede anular.
- **Reactivar no recupera las citas**: su hueco puede ser ya de otro. La pantalla lo dice antes de confirmar.
- **Quién**: los mismos que dan de baja, `ADMIN_CLINICA` y `RECEPCION`. Leer el aviso se audita como la lectura de una lista de citas.

### Bloqueos

Siempre en este orden: **agenda → paciente → citas**.

1. Una sola llamada a `AgendaLocks` con todos los profesionales y gabinetes de las citas que se van a anular. Una llamada por cita permitiría un interbloqueo entre dos bajas que los comparten en distinto orden.
2. El paciente, con `FOR UPDATE`.
3. Se vuelven a leer las citas y se comparan con las que vio el usuario.

Dar una cita, moverla y pasarla de `NO_SHOW` a `ARRIVED` bloquean solo a su paciente, con `FOR KEY SHARE`, después de la agenda. Ese bloqueo choca con el de la baja, pero no con el de editar una ficha (`FOR NO KEY UPDATE`): nadie espera en la agenda porque otra persona edite una ficha.

### Origen en el evento

`AppointmentCancelled` lleva un código cerrado, `CancellationOrigin`: `AGENDA` o `PATIENT_DEACTIVATION`. No lleva el motivo de la baja. **Una anulación con origen `PATIENT_DEACTIVATION` no envía ningún aviso al paciente** (M07): el motivo puede ser `DECEASED`.

El origen no se guarda en `appointment_status_history`, porque exige una migración. En el historial, una anulación por baja se ve igual que otra.

### Dependencias

`patients` declara `PatientAppointments` y `scheduling` la implementa, como `PatientAttendances` (ADR 0038).

## Consecuencias

- Después de una baja no queda ninguna cita futura activa del paciente, tampoco si alguien le da o le mueve una a la vez.
- La baja espera a quien esté cambiando la agenda de los mismos profesionales o gabinetes, y ellos a la baja.
- Los pacientes que ya estaban de baja con citas futuras no cambian: ninguna migración anula nada. Detectarlos y resolverlos es la segunda parte de M04-T10.

## Alternativas descartadas

- **Pedir que se anulen antes una a una**: más pasos, y entre la última y la baja alguien puede dar otra.
- **Anular al recibir un evento de la baja**: durante un rato habría citas activas de un paciente de baja, y un fallo las dejaría así.
- **Anular lo que haya al confirmar, sin comparar**: anularía citas que el usuario no ha visto.
- **Bloquear al paciente antes que la agenda**: es el orden contrario al de dar una cita, y habría interbloqueos.
