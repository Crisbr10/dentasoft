# 0037 — Citas sin solapes en la base de datos

Fecha: 2026-12-17 · Estado: aceptada, modificada por [0038](0038-casos-especiales-y-eventos-de-citas.md) (gabinete opcional, casos especiales y códigos del 409)

## Contexto

Un profesional o un gabinete no puede tener dos citas a la vez (M06-T01). Comprobarlo solo en la aplicación no basta: dos peticiones simultáneas ven el hueco libre y guardan las dos. Además, la cita apunta a un paciente, un profesional y un gabinete, que deben ser de la misma clínica.

## Decisión

### Dos restricciones de exclusión

La tabla `appointment` (V027) tiene dos restricciones `EXCLUDE USING gist` con `btree_gist` y `tstzrange`: una por clínica y profesional, y otra por clínica y gabinete.

- El intervalo no incluye la hora de fin (`[)`): una cita puede empezar justo cuando acaba la anterior.
- Solo cuentan las citas activas. `CANCELLED` y `NO_SHOW` conservan la cita, pero **liberan el hueco**, para que recepción pueda dar ese rato a otra persona. La agenda puede mostrar dos citas en la misma franja: la no presentada y la nueva.
- Reactivar o mover una cita a un hueco ocupado también falla.
- `btree_gist` es una extensión de confianza de PostgreSQL: la crea la propia migración, sin superusuario.

### Intervalo con sentido

`ends_at > starts_at` y como máximo 12 horas de tiempo real. Así, una fecha equivocada no bloquea a un profesional durante días.

### Referencias con la clínica

Las claves foráneas a `patient`, `practitioner_role` y `location` llevan `tenant_id`. PostgreSQL las comprueba sin Row Level Security, así que sin él se podría apuntar a un registro de otra clínica.

### El error no dice nada de la otra cita

`AppointmentWriter` escribe la cita al momento y convierte el rechazo en un 409 estable: `urn:dentasoft:problem:appointment-slot-taken`, «Franja ocupada». No dice si lo ocupado es el profesional o el gabinete, ni lleva la excepción original, cuyo detalle contiene los datos de la otra cita.

Dos escrituras solapadas en el mismo instante pueden esperarse la una a la otra. PostgreSQL corta entonces una con un interbloqueo (`40P01`) en lugar del solape, y se responde con el mismo 409. Esto vale mientras la escritura de la cita sea lo único que pueda interbloquearse en ese punto de la transacción.

### Datos

- Códigos en inglés, como en el resto de tablas y cerca de FHIR Appointment. Estados: `SCHEDULED`, `CONFIRMED`, `ARRIVED`, `IN_PROGRESS`, `FULFILLED`, `NO_SHOW` y `CANCELLED`. Tipos de visita: `FIRST_VISIT`, `CHECK_UP`, `TREATMENT`, `EMERGENCY` y `OTHER`.
- `reason` y `notes` van cifrados ([ADR 0026](0026-cifrado-de-campos-sensibles.md)).
- Una cita no se borra ni cambia de paciente: la aplicación no tiene permiso para ello.

## Consecuencias

- Ningún camino de escritura, presente o futuro, puede crear un solape.
- Toda escritura de una cita pasa por `AppointmentWriter`; si no, el solape llega al cliente como un 500.
- Liberar el hueco de las no presentadas exige que una cita futura no se pueda marcar así: lo comprueba M06-T02.
- Solapar citas a propósito (por ejemplo, dos pacientes con el mismo profesional en dos gabinetes) no es posible. Si una clínica lo necesita, hará falta otra decisión.

## Alternativas descartadas

- **Comprobar el solape solo en la aplicación**: no protege de dos peticiones a la vez.
- **Bloquear al profesional y al gabinete antes de comprobar**: funciona solo si todos los caminos lo hacen, y serializa todas sus citas, no solo las que chocan.
- **Tabla de huecos con clave única**: obliga a una duración fija y a varias filas por cita.
