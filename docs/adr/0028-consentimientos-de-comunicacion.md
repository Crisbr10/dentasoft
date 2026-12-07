# 0028 — Consentimientos de comunicación: por finalidad y canal, de solo inserción y «no» por defecto

Fecha: 2026-12-06 · Estado: aceptada

## Contexto

M04-T04 registra los consentimientos del paciente. M07 los consultará antes de cada envío por email, WhatsApp o SMS, y M12 los firmará en tablet.

- **Dentasoft trata datos de salud**, pero no los trata con el consentimiento del paciente. La base es la asistencia sanitaria (RGPD art. 9.2.h) y la obligación de llevar la historia clínica (Ley 41/2002). Si el consentimiento fuera la base, una revocación obligaría a dejar de tratar la historia, y eso la ley no lo permite.
- **Las comunicaciones sí dependen del paciente**: recordatorios, avisos y publicidad. La publicidad por medios electrónicos exige consentimiento previo (LSSI art. 21).
- **El consentimiento hay que poder probarlo** (RGPD art. 7.1): quién, cuándo, cómo y qué texto aceptó.
- **Revocar tiene que ser tan fácil como conceder** (RGPD art. 7.3).
- **Un menor de 14 años no consiente por sí mismo**: lo hace quien ejerce la patria potestad o la tutela (LOPDGDD art. 7).

## Decisión

### Qué se consiente

- **Solo comunicaciones, por finalidad y canal.** El consentimiento no es una base del tratamiento clínico: no se pide ni se registra para atender al paciente.
- **Finalidades** (`ContactPurpose`, una lista cerrada en el código):
  - `APPOINTMENT_REMINDERS`: recordatorios de citas.
  - `SERVICE_NOTICES`: avisos, como confirmaciones o documentos disponibles.
  - `MARKETING`: publicidad.
- **Canales** (`ContactChannel`): `EMAIL`, `WHATSAPP` y `SMS`.
- **M07 clasifica cada mensaje en una finalidad**, así que la lista está en el código. En M04-T07 la clínica elegirá cuáles ofrece, pero no podrá crear finalidades nuevas ([ADR 0031](0031-finalidades-de-consentimiento-que-ofrece-la-clinica.md)).

### «No» por defecto

- **`patients.ContactConsents.check(patientId, purpose, channel)`** está en la raíz del módulo. Devuelve si se puede escribir al paciente y el motivo:
  - `GRANTED`: hay una concesión vigente.
  - `NO_CONSENT`: no hay ningún registro para esa finalidad y canal. Nunca se presupone.
  - `REVOKED`: el último registro es una revocación.
  - `PATIENT_INACTIVE`: el paciente está dado de baja.
- **Lee la base de datos en cada consulta, sin caché**: una revocación cuenta desde que se confirma su transacción.
- **No pasa por `@PreAuthorize`** porque la llaman procesos sin usuario, después de fijar la clínica (ADR 0013).
- **No queda en `audit_log`**: M07 registra cada envío y su motivo. Las lecturas y los cambios de la API REST sí se auditan.

### Historial de solo inserción

- **`consent_record` (V020) solo admite inserciones.** Cada fila es una concesión (`GRANTED`) o una revocación (`REVOKED`). `dentasoft_app` no tiene `UPDATE` ni `DELETE`.
- **El estado actual es la última fila de cada paciente, finalidad y canal**, ordenada por una columna de identidad (`sequence_number`, única por paciente, finalidad y canal). No hay una tabla de estado que se pueda desincronizar del historial. Como ese número decide si gana la concesión o la revocación, solo lo asigna la base de datos: es `GENERATED ALWAYS` y la aplicación no tiene permiso de `INSERT` sobre esa columna, porque `GENERATED ALWAYS` por sí solo se salta con `OVERRIDING SYSTEM VALUE`, que solo exige permiso de inserción.
- **Cada registro bloquea antes la fila del paciente.** Los registros de un mismo paciente se confirman uno tras otro, en el orden de su secuencia.
- **Se puede revocar sin una concesión previa**: así queda constancia de que el paciente se negó.

### Prueba de cada registro

- **Quién lo registró y cuándo**: `created_by` y `created_at`.
- **Cómo se obtuvo**: `obtained_via` (`IN_PERSON`, `TABLET`, `WEB`, `PAPER`, `PHONE`).
- **El texto legal aceptado** (`consent_text_id`): obligatorio al conceder.
  - Una clave foránea compuesta `(tenant_id, consent_text_id, purpose)` obliga a que el texto sea de la misma clínica y de la misma finalidad.
- **El documento firmado** (`evidence_document_id`): opcional. Su clave foránea llega con los documentos (M05) y la firma (M12).
- **Quién consintió en nombre del paciente** (`representative_contact_id`):
  - Una clave foránea compuesta `(tenant_id, patient_id, representative_contact_id, representative_kind)` hacia `patient_contact` obliga a que sea un contacto `GUARDIAN` del mismo paciente y clínica. `representative_kind` solo admite `GUARDIAN`.
  - Mientras tenga registros, ese contacto no puede cambiar de tipo.

### Textos legales

- **`consent_text` (V020) solo admite inserciones.** Cada fila es una versión del texto de una finalidad en un idioma: `purpose`, `language`, `text_version` y `body`. Su fecha es `created_at`.
- **El número de versión es correlativo** por clínica, finalidad e idioma, y lo asigna el servidor. `UNIQUE (tenant_id, purpose, language, text_version)` evita que dos publicaciones a la vez reciban el mismo.
- **Corregir un texto es publicar otra versión.** Un consentimiento siempre apunta a la versión que se aceptó.
- **Un endpoint mínimo para `ADMIN_CLINICA`** publica y lista versiones. La pantalla de Configuración llega con M04-T07.

### Menores

- **Conceder exige un representante si el paciente tiene menos de 14 años**, contados en la zona horaria de la clínica.
- **Sin fecha de nacimiento no se concede**: el error pide registrarla. No se exige un representante a quien puede ser adulto.
- **Revocar nunca exige representante.**

### Quién registra

| Acción | Roles |
| --- | --- |
| Conceder | `ADMIN_CLINICA`, `ODONTOLOGO`, `HIGIENISTA`, `RECEPCION` |
| Revocar | Los anteriores y `FACTURACION`: revocar siempre favorece al paciente |
| Consultar el estado y el historial | Los anteriores |
| Publicar textos legales | `ADMIN_CLINICA` |

## Consecuencias

- **M07 solo ve una interfaz**, con la respuesta y el motivo, sin las clases internas de `patients`.
- **El historial no depende de la disciplina del código**: la base de datos rechaza cualquier cambio o borrado de un consentimiento.
- **Calcular el estado actual es una consulta** sobre un índice `(tenant_id, patient_id, purpose, channel, sequence_number)`, no una fila. El volumen por paciente es pequeño.
- **Mientras no haya gestión de tutores, un menor no puede conceder** si su tutor no está en `patient_contact`.
- **Añadir una finalidad o un canal es un cambio de código y de migración** (la restricción `CHECK`), no de configuración.

## Alternativas descartadas

- **Pedir consentimiento para el tratamiento clínico**: no es su base legal, y revocarlo no puede detener la historia clínica.
- **Una fila por finalidad y canal, actualizada**: perdería el historial o necesitaría copias como las del ADR 0027 sin ganar nada.
- **Una tabla de estado junto al historial**: dos fuentes que deben coincidir. El cálculo es barato.
- **Finalidades libres de cada clínica**: M07 no sabría qué finalidad corresponde a cada mensaje.
- **Exigir representante sin fecha de nacimiento**: trataría como menor a quien puede ser adulto.
