# 0031 — Finalidades de consentimiento que ofrece la clínica

Fecha: 2026-12-07 · Estado: aceptada

## Contexto

Los consentimientos de comunicación van por finalidad y canal, son de solo inserción y la respuesta por defecto es «no» (ADR 0028). Las finalidades son una lista cerrada (`ContactPurpose`: recordatorios de cita, avisos del servicio y publicidad), y el ADR 0028 dejó para M04-T07 que cada clínica eligiera cuáles ofrece.

Hay que decidir qué pasa cuando una clínica deja de ofrecer una finalidad que ya tiene consentimientos, por ejemplo la publicidad. Esos consentimientos son pruebas: dicen qué aceptó cada paciente, cuándo y con qué texto. No se pueden borrar ni cambiar. Tampoco se puede seguir escribiendo a los pacientes para algo que la clínica ya no hace.

## Decisión

- **La clínica no crea finalidades**: solo ofrece o deja de ofrecer las de `ContactPurpose`. La elección se guarda en `consent_purpose_setting` (V024), una fila por clínica y finalidad, con aislamiento por clínica y auditada en `audit_log` (`CONSENT_PURPOSE`).
- **Una finalidad sin fila se ofrece.** Las clínicas que ya existían siguen igual sin migrar datos.
- **Mientras una finalidad no se ofrece**:
  - No se puede conceder un consentimiento para ella: `409` con `type` `urn:dentasoft:problem:purpose-not-offered` (ADR 0030).
  - `ContactConsents.check` responde «no» con el motivo `PURPOSE_DISABLED`, aunque el último registro del paciente sea una concesión. Las notificaciones (M07) no envían nada.
  - Los consentimientos de la pantalla del paciente salen como no permitidos y marcados como no ofrecidos (`offered: false`).
  - **No se borra ni se cambia ningún registro** de `consent_record`: el historial sigue completo y la exportación (ADR 0029) lo incluye.
  - **Revocar sigue permitido**: retirar el consentimiento es un derecho del paciente, y la revocación vale si la finalidad se vuelve a ofrecer.
- **Al volver a ofrecerla**, el último registro de cada paciente decide de nuevo: lo concedido y no revocado vuelve a valer, y lo revocado sigue revocado.
- El motivo de `check` sigue este orden: paciente inexistente, paciente de baja, finalidad no ofrecida y, por último, el último registro.
- Solo `ADMIN_CLINICA` lee y cambia las finalidades (`GET` y `PUT /api/v1/clinic/consent-purposes`). Los roles que registran consentimientos ven si se ofrece cada una en los consentimientos del paciente.

## Consecuencias

- Desactivar una finalidad es reversible y no pierde pruebas. Reactivarla no pide los consentimientos otra vez.
- Si la clínica quiere que una finalidad reactivada empiece de cero, tiene que registrar las revocaciones, una por paciente. Así queda la prueba de cada una.
- `ContactPermission.Reason` tiene un valor nuevo. Quien lo consuma, como M07, debe tratar cualquier motivo distinto de `GRANTED` como «no», que es lo que ya devuelve `allowed()`.
- Cada consulta de `check` lee también la elección de la finalidad: es una fila por clínica y finalidad, buscada por su índice único.

## Alternativas descartadas

- **Revocar todos los consentimientos al desactivar**: escribiría registros que el paciente no pidió y obligaría a pedirlos de nuevo al reactivar.
- **Borrar los consentimientos de la finalidad**: perdería las pruebas, y la tabla es de solo inserción (ADR 0028).
- **Responder `NO_CONSENT` en lugar de un motivo propio**: el «no» sería el mismo, pero las notificaciones no podrían explicar por qué no se envió un mensaje.
- **Guardar las finalidades en `clinic_settings`**: los consentimientos son del módulo `patients`, y `tenancy` no debe conocer `ContactPurpose`.
