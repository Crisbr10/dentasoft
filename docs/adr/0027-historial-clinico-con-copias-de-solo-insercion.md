# 0027 — Historial clínico con copias de solo inserción, exigidas por la base de datos

Fecha: 2026-12-06 · Estado: aceptada

## Contexto

M04-T03 abre la API de antecedentes médicos y alergias (`medical_history` y `allergy`, V016). AGENTS.md pide que lo clínico no se sobrescriba: cada cambio debe dejar la versión anterior intacta.

- **Las tablas ya existen** con una fila por registro, `@Version`, borrado lógico y claves foráneas compuestas por clínica.
- **Sus textos van cifrados** con la clínica y `tabla.columna` como datos autenticados (ADR 0026).
- **«Sin alergias conocidas» no es «no consta»**: es una confirmación de un profesional, y es un dato de seguridad del paciente.
- **Una alergia grave se avisa en otros módulos** (odontograma, planes), que no deben leer las clases internas de `patients`.

## Decisión

### Estado actual y copias

- **`medical_history` y `allergy` guardan el estado actual**, como hasta ahora. Cada alta, cambio o baja añade una **copia completa** de la versión que deja en `medical_history_version` o `allergy_version` (V019), con el tipo de cambio (`CREATED`, `UPDATED`, `WITHDRAWN`), la versión del registro y quién y cuándo (`created_by`, `created_at`).
- **Las copias son de solo inserción**: `dentasoft_app` solo tiene `INSERT` y `SELECT` sobre ellas, sin `UPDATE`; ninguna tabla tiene `DELETE` (V001).
- **Cada columna de una copia se cifra con su propio contexto** (`allergy_version.substance`, no `allergy.substance`): la aplicación vuelve a cifrar el valor, no copia el texto cifrado del registro. Un valor de una copia puesto en el registro no se descifra.
- **La base de datos exige la copia**: un trigger de restricción diferido en cada tabla comprueba, al confirmar la transacción, que cada `UPDATE` sube la versión y que la versión que deja cada `INSERT` o `UPDATE` tiene su copia con la misma gravedad, retirada y confirmación. Un camino de código nuevo que olvide la copia, o que cambie el registro sin subir la versión, falla en lugar de perder el historial.
- **`ClinicalHistoryRecorder`** guarda el registro y su copia; el servicio no repite ese paso.

### Estado de las alergias

- **`medical_history.no_known_allergies_confirmed_at/_by`** guardan la confirmación explícita. El estado calculado es `UNKNOWN`, `NO_KNOWN_ALLERGIES` o `ALLERGIES`.
- **Registrar una alergia cancela la confirmación**; no se puede confirmar con alergias vigentes (409); retirar la última deja el estado en `UNKNOWN`, nunca en `NO_KNOWN_ALLERGIES`.
- **La sustancia no cambia**: una mal escrita se retira como `ENTERED_IN_ERROR` y se registra otra. El motivo de baja es una lista cerrada (`ENTERED_IN_ERROR`, `RESOLVED`, `REFUTED`), sin texto libre que pueda llevar datos de salud.
- **Gravedad `UNKNOWN`**: una alergia sin gravedad indicada se avisa igual que una grave.

### Concurrencia

- **Cada cambio clínico bloquea primero la fila del paciente** (`SELECT … FOR UPDATE`) y solo después lee o cambia sus antecedentes y alergias. Los cambios de un paciente van uno tras otro y siempre bloquean en el mismo orden, sin interbloqueos.
- **Los triggers diferidos comprueban también la regla de las alergias** (una confirmación y una alergia vigente no pueden convivir). Es una red de seguridad: sin el bloqueo, la segunda transacción fallaría al confirmar en lugar de responder 409.
- **Cada edición lleva la versión leída**: si ha cambiado, 409.

### Alerta para otros módulos

- **`patients.AllergyAlerts`**, en la raíz del módulo, devuelve el estado y las alergias graves o de gravedad desconocida (id, sustancia y gravedad), sin notas. Solo para `ODONTOLOGO` e `HIGIENISTA`, y cada llamada queda en `audit_log` (`ALLERGY_ALERT`).

## Consecuencias

- **El historial no depende de la disciplina del código**: la base rechaza un cambio sin copia, y las copias no se pueden modificar desde la aplicación.
- **Leer el estado actual sigue siendo una fila**, sin reconstruirlo a partir de eventos.
- **Se guarda el dato dos veces** (registro y última copia). Es poco volumen por paciente.
- **Todo `UPDATE` de estas tablas necesita su copia**, también los que vengan con la baja del paciente (M04-T05) o una importación: tienen que pasar por `ClinicalHistoryRecorder`.
- **Las columnas de las copias están en el simulacro de restauración** (`restaurar.sh`) y en `EncryptedColumnsTests`.

## Alternativas descartadas

- **Filas que solo se añaden en `allergy` y `medical_history`**: rompe las claves foráneas, la unicidad por paciente y el `@Version`, sin proteger más que las copias.
- **Copias escritas por un trigger**: no puede volver a cifrar con el contexto de la copia, porque las claves no están en la base.
- **Copias que guardan el texto cifrado del registro**: un valor del historial se podría devolver al registro y se descifraría.
- **Auditoría (`audit_log`) como historial**: no guarda valores clínicos, y no debe.
- **Texto libre en el motivo de baja**: sería otro campo de salud que cifrar y revisar.
