# 0029 — Baja de pacientes reversible, plazo de conservación por clínica y exportación del derecho de acceso

Fecha: 2026-12-06 · Estado: aceptada, modificada por la [0039](0039-supresion-de-pacientes-al-vencer-la-conservacion.md) y la [0043](0043-baja-de-un-paciente-con-citas.md)

## Contexto

M04-T05 decide qué pasa cuando un paciente deja de serlo y cómo se le entregan sus datos.

- **La historia clínica no se borra a voluntad.** El centro la conserva, como mínimo, cinco años desde el alta de cada proceso asistencial (Ley 41/2002, art. 17.1). Algunas comunidades exigen más; por ejemplo, Cataluña pide quince años (Ley 21/2000, art. 12). Por eso una baja nunca borra nada.
- **El paciente tiene derecho de acceso** a sus datos (RGPD art. 15), incluida su historia clínica (Ley 41/2002, art. 18). La entrega contiene datos de salud.
- **`ADMIN_CLINICA` por sí solo no ve datos de salud** (ADR 0015). Solo `ODONTOLOGO` e `HIGIENISTA` leen antecedentes y alergias. Desde M02-T13, un usuario puede tener varios roles en la misma clínica.
- **Lo clínico no se sobrescribe** (ADR 0027): retirar una alergia exige un motivo clínico (`ENTERED_IN_ERROR`, `RESOLVED`, `REFUTED`).
- **Todavía no hay agenda** (M06), así que no se sabe cuál fue la última asistencia.

## Decisión

### Baja y reactivación

- **Un paciente se da de baja; no se borra.** `patient.deleted_at` marca el estado actual.
- **Cada cambio deja su registro.** Una baja o una reactivación añade una fila a `patient_status_change`, que es de solo inserción (V021). La fila guarda la acción, el motivo, quién y cuándo.
- **La base de datos lo exige.** Un trigger diferido rechaza, al confirmar la transacción, estos cambios:
  - Un cambio de `deleted_at` sin su fila para la versión que deja.
  - Un cambio de `deleted_at` que no sube la versión.
  - Un paciente que se crea ya dado de baja.
  - Una actualización que baja la versión del paciente (V022), para que ningún cambio de estado reutilice la fila de una versión anterior.
- **Los motivos son listas cerradas**, distintas para cada acción, porque un texto libre podría contener datos de salud:
  - `PatientDeactivationReason`: `DUPLICATE`, `ENTERED_IN_ERROR`, `TRANSFERRED`, `DECEASED`, `PATIENT_REQUEST`, `NO_LONGER_ATTENDING`.
  - `PatientReactivationReason`: `DEACTIVATED_IN_ERROR`, `PATIENT_RETURNED`.
- **Quién**: dan de baja `ADMIN_CLINICA` y `RECEPCION`. Solo `ADMIN_CLINICA` reactiva, porque es el único que ve a los pacientes de baja.
- **La baja no toca nada más** de la ficha; desde el [ADR 0043](0043-baja-de-un-paciente-con-citas.md) sí anula las citas futuras. Contactos, antecedentes, alergias y consentimientos quedan tal cual. Retirar las alergias con un motivo clínico falsearía la historia, y además la baja dejaría de ser reversible: una reactivación devuelve al paciente exactamente como estaba.
- **Un paciente de baja es de solo lectura.** Para cambiar algo hay que reactivarlo. `ContactConsents` responde `PATIENT_INACTIVE`, así que no se le escribe.

### Quién ve a los pacientes de baja

- **Solo `ADMIN_CLINICA`**, y solo si lo pide. La búsqueda tiene el filtro `status` (`ACTIVE` por defecto, `DEACTIVATED` o `ALL`). Cualquier valor distinto de `ACTIVE` exige `ADMIN_CLINICA`.
- **Para los demás roles no existen.** Todos los endpoints de un paciente de baja (ficha, contactos, datos clínicos y consentimientos) responden 404.
- **El administrador ve la ficha administrativa**, con la fecha y el motivo de la baja. Los datos clínicos siguen fuera de su alcance.
- **La agenda sigue la misma regla** (M06-T05). El listado de citas lleva el nombre y los apellidos de cada paciente, y ningún otro dato suyo. Si está de baja, solo `ADMIN_CLINICA` ve el nombre; los demás roles ven «Paciente dado de baja».
- **Una excepción deliberada.** Un alta con el documento de un paciente de baja responde 409 («existe una ficha dada de baja»), sin ningún dato del paciente. Esto revela a quien puede crear pacientes que esa persona tuvo una ficha en la clínica. Se acepta porque ese usuario es personal de la misma clínica y ya tiene el documento delante, y porque así no se duplica la historia clínica: el administrador reactiva la ficha existente.

### Plazo de conservación

- **La plataforma fija un mínimo**: `dentasoft.patients.retention.minimum-years`, 5 por defecto. La aplicación no arranca si se configura por debajo de 5. **Desde M04-T08 son 15 años, nunca menos, y las clínicas con menos guardado se subieron a 15 ([ADR 0039](0039-supresion-de-pacientes-al-vencer-la-conservacion.md)).**
- **Cada clínica puede subirlo** con `clinic_settings.retention_years`, entre 5 y 100. Si lo deja vacío, se aplica el mínimo. Antes de fijarlo, la clínica debe comprobar la normativa de su comunidad autónoma: Dentasoft no la conoce ni la aplica por ella.
- **El plazo de la clínica nunca se borra por omisión.** `PUT /api/v1/clinic/settings` sin el plazo, o con `null`, conserva el guardado. Así, un cliente que solo cambia otros ajustes no puede acortarlo sin querer. Volver al mínimo de la plataforma es una acción explícita: `POST /api/v1/clinic/settings/retention-reset`, solo para `ADMIN_CLINICA` y con la versión leída.
- **Cada cambio del plazo queda auditado** con el valor anterior y el nuevo (`null` si se aplica el mínimo). Lo escribe la propia base de datos (V023), igual que los cambios de roles (V018), porque la aplicación no puede escribir `audit_log.details`. Un cambio sin usuario identificado se rechaza.
- **Dentasoft no borra ni anonimiza nada en esta fase.** Solo calcula desde qué fecha se podría: `eligibleFrom` = última asistencia + plazo, en la zona horaria de la clínica. El borrado o la anonimización llegarán en otra tarea (M04-T08). **M04-T08 eligió la supresión en dos fases: bloqueo y destrucción ([ADR 0039](0039-supresion-de-pacientes-al-vencer-la-conservacion.md)).**
- **La última asistencia, mientras no haya agenda**, es la fecha más reciente entre el último cambio clínico (`medical_history_version` y `allergy_version`) y el alta del paciente. `lastCareSource` dice de cuál de las dos sale: `CLINICAL_RECORD` o `PATIENT_CREATED`. Desde M06-T02 cuenta también la última cita atendida, con la fuente `APPOINTMENT_ATTENDED` ([ADR 0038](0038-casos-especiales-y-eventos-de-citas.md)).
  - La ley cuenta el plazo desde el alta de cada proceso asistencial, y el alta de un proceso nunca es anterior a su último registro. Por eso esta aproximación solo puede retrasar la fecha, nunca adelantarla.

### Exportación (derecho de acceso)

- **Quién**: un usuario con `ADMIN_CLINICA` **y además** `ODONTOLOGO` o `HIGIENISTA`.
  - Es un trámite administrativo que también puede tocar a pacientes de baja, por eso exige `ADMIN_CLINICA`.
  - Contiene datos de salud, por eso exige además un rol clínico.
  - Con los dos requisitos, nadie ve en la exportación nada que no pudiera ver ya.
- **Se descarga y ya.** `GET /api/v1/clinic/patients/{id}/export` genera el JSON en memoria y lo devuelve como adjunto, con `Cache-Control: no-store`. No se guarda nada: ni en disco, ni en S3, ni en la base de datos.
- **Tiene versión de formato.** El documento empieza con `formatVersion` y `generatedAt`. Un cambio incompatible sube la versión.
- **Se audita con un tipo propio**: una sola entrada `PATIENT_EXPORT` con el id del paciente, y también los intentos denegados. Las lecturas internas de la exportación no dejan entradas sueltas.
- **Incluye todos los módulos.** Un test busca en el esquema las tablas con `patient_id` y falla si alguna no aparece en la exportación. Cada módulo futuro con datos del paciente aporta su sección a través de una interfaz pública de `patients`.
- **Nada de su contenido llega a los logs.** Los `toString()` de la exportación no muestran datos, y un test lo comprueba.
- El formato, campo a campo, está en [Exportación de los datos de un paciente](../operaciones/exportacion-datos-paciente.md).

## Consecuencias

- **Una baja por error se deshace sin pérdida.** Además, el historial de bajas y reactivaciones lo garantiza la base de datos, no solo la aplicación.
- **La recepción puede dar de baja, pero no deshacerlo**: tiene que pedírselo al administrador.
- **Una clínica cuyo administrador no es clínico** necesita que un odontólogo o un higienista tenga también `ADMIN_CLINICA` para exportar.
- **La fecha de última asistencia puede cambiar**: desde M06-T02 cuentan también las citas atendidas (`APPOINTMENT_ATTENDED`, [ADR 0038](0038-casos-especiales-y-eventos-de-citas.md)).
- **Cada módulo nuevo con `patient_id` tiene que añadir su sección** a la exportación, o el test de cobertura falla.

## Alternativas descartadas

- Borrado físico, o anonimización inmediata al dar de baja: incumple el plazo legal de conservación.
- Retirar antecedentes y alergias al dar de baja: falsea la historia clínica y hace irreversible la baja.
- Un plazo fijo de 5 años: no cubre las comunidades que exigen más.
- Exportación solo con `ADMIN_CLINICA`: rompe la regla de que ese rol no ve datos de salud.
- Exportación con cualquier `ODONTOLOGO`: no alcanza a los pacientes de baja, que ese rol no ve.
- Generar la exportación en segundo plano y guardarla en S3: deja una copia de datos de salud fuera de la historia, y además ningún endpoint puede ser asíncrono.
