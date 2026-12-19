# Exportación de los datos de un paciente

Cuando un paciente ejerce su derecho de acceso (artículo 15 del RGPD), la clínica le entrega todos los datos que guarda sobre él en un fichero JSON. La decisión de diseño está en el [ADR 0029](../adr/0029-baja-conservacion-y-exportacion-de-pacientes.md#exportación-derecho-de-acceso).

## Quién la genera

Un usuario de la clínica con `ADMIN_CLINICA` **y además** `ODONTOLOGO` o `HIGIENISTA`.

- `ADMIN_CLINICA` permite llegar también a los pacientes dados de baja.
- El rol clínico permite ver los datos de salud que contiene.

Cualquier otro usuario recibe un 403. Un paciente de otra clínica, o que no existe, da un 404.

## Cómo se obtiene

`GET /api/v1/clinic/patients/{id}/export`, con la cabecera `X-Clinic-Id` de la clínica activa.

- La respuesta es `application/json`, como adjunto: `paciente-<número de historia>.json`. El nombre nunca lleva el nombre del paciente.
- Lleva `Cache-Control: no-store`.
- Funciona igual para pacientes activos y dados de baja. Un paciente **bloqueado** (fin del plazo de conservación, [ADR 0039](../adr/0039-supresion-de-pacientes-al-vencer-la-conservacion.md)) da un 404 también aquí: para él existe la [exportación legal](#exportación-legal-de-un-paciente-bloqueado).

## Qué no se guarda

El documento se genera en memoria para esa respuesta y no se guarda en ningún sitio: ni en disco, ni en S3, ni en la base de datos, ni en caché. Si hace falta otra copia, se vuelve a generar.

Nada de su contenido llega a los logs.

## Registro de auditoría

Cada exportación deja **una sola** entrada en el registro de auditoría: acción `READ`, tipo `PATIENT_EXPORT` y el id del paciente.

- Los intentos denegados también quedan registrados, con el resultado `DENIED`.
- Las lecturas internas de la exportación no dejan entradas sueltas.

## Exportación legal de un paciente bloqueado

Al vencer el plazo de conservación, el paciente se bloquea y desaparece para la clínica: ni la ficha, ni las búsquedas, ni la exportación normal lo encuentran. Si en ese plazo de bloqueo llega un requerimiento (una reclamación, un procedimiento judicial o la petición de una autoridad), la clínica todavía conserva sus datos y puede entregarlos con la exportación legal.

`POST /api/v1/clinic/patient-erasures/{patientId}/legal-export`, con la cabecera `X-Clinic-Id` y el cuerpo `{"reason": "CLAIM"}`.

- **Quién**: solo `ADMIN_CLINICA`. No hace falta un rol clínico: es una obligación de la clínica, no una consulta clínica. Cualquier otro usuario recibe un 403.
- **Motivo obligatorio**: `reason` es uno de `CLAIM`, `JUDICIAL_PROCEEDING` o `AUTHORITY_REQUEST` (los de las retenciones legales). Sin motivo, o con otro valor, la respuesta es un 400. No hay texto libre.
- **Qué devuelve**: el mismo documento que la exportación normal, con la misma versión de formato y las mismas secciones y campos, y como adjunto `paciente-<número de historia>.json` (`Cache-Control: no-store`). Cada sección lleva los datos que el paciente tenía antes de bloquearse: ficha, contactos, antecedentes, alergias, consentimientos, citas con su historial de estados, documentos y retenciones legales. Con tres diferencias, que son las del bloqueo:
  - `patient` lleva `deactivatedAt` y `deactivationReason` con el valor `RETENTION_EXPIRED`.
  - `statusChanges` termina con esa baja.
  - `erasure` lleva la constancia del bloqueo.

  `retention` no cambia de valores, pero ya no se calcula de nuevo: las citas del paciente están ocultas, así que se toma de `erasure` (`lastCareDate`, `retentionYears` y `eligibleFrom`), con `lastCareSource` de dónde salió la fecha.
- **A quién**: solo a un paciente bloqueado de la clínica activa. Un paciente en uso o dado de baja (que tiene la exportación normal), uno ya destruido o de otra clínica dan un 404.
- **Nada más se abre**: el paciente sigue bloqueado y oculto para todas las demás rutas, la exportación normal incluida. Cada sección lo lee con una consulta propia de esta exportación (`PatientDataExportSection.contentOfBlocked`); las restricciones que ocultan al paciente siguen puestas.
- **Auditoría**: cada exportación deja una entrada `BLOCKED_PATIENT_EXPORT` (también los intentos denegados), nunca una `PATIENT_EXPORT`. La base de datos añade otra sobre el paciente con el subtipo `BLOCKED_PATIENT_EXPORTED` y el código del motivo (`record_blocked_patient_export`, V030), porque la aplicación no puede escribir los detalles de una entrada.
- **Qué no se guarda**: como la normal, se genera en memoria y no se guarda en ningún sitio.

Cada exportación legal deja **dos** entradas en el registro de auditoría. La primera la escribe la aplicación: acción `READ`, tipo `BLOCKED_PATIENT_EXPORT` y el id del paciente, también en los intentos denegados, con el resultado `DENIED`. Es un tipo propio, distinto de `PATIENT_EXPORT`, para que nunca pase por una exportación del derecho de acceso. La aplicación no puede escribir los detalles de una entrada (V004), así que la segunda la escribe la base de datos (`record_blocked_patient_export`): acción `READ` sobre el paciente, con el subtipo `BLOCKED_PATIENT_EXPORTED` y el código del motivo en los detalles. Esa segunda solo aparece en las exportaciones hechas, nunca en los intentos denegados.

## Versión del formato

El documento empieza por `formatVersion`. La versión actual es la **1**.

- Un cambio incompatible sube la versión: quitar o renombrar un campo, o cambiar su tipo o su significado.
- Añadir un campo, o una sección nueva de otro módulo, no la sube. Quien lea el fichero debe ignorar los campos que no conozca.
- Cualquier cambio de campos se refleja en este documento y en el test que fija los nombres (`PatientExportApiTests`).

## Contenido

Los nombres de los campos están en inglés y en camelCase. Las fechas con hora son instantes ISO 8601 en UTC (`2026-03-10T23:30:00Z`); las fechas sin hora, `AAAA-MM-DD`. Los campos sin valor aparecen con `null`. Las listas van de lo más antiguo a lo más reciente.

| Campo | Contenido |
| --- | --- |
| `formatVersion` | Versión del formato. |
| `generatedAt` | Cuándo se generó el documento. |
| `clinicId` | Id de la clínica. |
| `patient` | Ficha administrativa. |
| `contacts` | Contactos del paciente, también los retirados. |
| `medicalHistory` | Antecedentes actuales y todas sus versiones. |
| `allergies` | Alergias, también las retiradas, con todas sus versiones. |
| `consents` | Consentimientos de contacto y los textos que se aceptaron. |
| `statusChanges` | Bajas y reactivaciones. |
| `retention` | Plazo de conservación calculado. |
| `legalHolds` | Retenciones legales, también las levantadas. |
| `erasure` | Constancia del bloqueo, si el paciente está bloqueado; si no, `null`. |

Los usuarios que hicieron cada cambio (`createdBy`, `noKnownAllergiesConfirmedBy`) aparecen por su id.

### `patient`

`id`, `recordNumber` (número de historia), `givenName`, `familyName`, `birthDate`, `sex`, `nationalId` (DNI o NIE, descifrado), `phone`, `email`, `addressLine`, `postalCode`, `city`, `province`, `countryCode`, `preferredLanguage`, `createdAt`, `updatedAt`, `deactivatedAt` y `deactivationReason` (los dos últimos, solo si el paciente está de baja; en uno bloqueado, `RETENTION_EXPIRED`).

### `contacts`

Lista. Cada contacto: `id`, `kind`, `name`, `phone`, `createdAt`, `updatedAt` y `deletedAt` (si se retiró).

### `medicalHistory`

- `current`: los antecedentes tal como están, o `null` si no hay. Campos: `id`, `conditions`, `medications`, `notes`, `noKnownAllergiesConfirmedAt`, `noKnownAllergiesConfirmedBy`, `createdAt`, `updatedAt` y `deletedAt`.
- `versions`: cada versión guardada, con `recordVersion`, `change` (`CREATED`, `UPDATED` o `WITHDRAWN`), `conditions`, `medications`, `notes`, `noKnownAllergiesConfirmedAt`, `noKnownAllergiesConfirmedBy`, `createdAt` y `createdBy`.

### `allergies`

Lista. Cada alergia: `id`, `substance`, `severity`, `notes`, `createdAt`, `updatedAt`, `deletedAt` (si se retiró) y `versions`.

Cada versión: `recordVersion`, `change`, `substance`, `severity`, `notes`, `withdrawalReason` (solo en la retirada), `createdAt` y `createdBy`.

### `consents`

- `records`: cada concesión o revocación, en el orden en que se registró. Campos: `id`, `sequenceNumber`, `purpose`, `channel`, `action` (`GRANTED` o `REVOKED`), `obtainedVia`, `consentTextId`, `representativeContactId`, `evidenceDocumentId`, `createdAt` y `createdBy`.
- `texts`: los textos legales que citan esas concesiones. Campos: `id`, `purpose`, `language`, `textVersion`, `body` y `createdAt`.

### `statusChanges`

Lista. Cada baja o reactivación: `action` (`DEACTIVATED` o `REACTIVATED`), `reason`, `createdAt` y `createdBy`.

### `retention`

Lo mismo que muestra `GET /api/v1/clinic/patients/{id}/retention`: `lastCareDate`, `lastCareSource`, `retentionYears` y `eligibleFrom`. Es un cálculo, no un dato guardado. En un paciente bloqueado (exportación legal) son los valores con que se bloqueó.

### `legalHolds`

Lista. Cada retención legal: `reason` (`CLAIM`, `JUDICIAL_PROCEEDING` o `AUTHORITY_REQUEST`), `note` (descifrada), `placedAt` y `releasedAt` (si se levantó). Mientras una está activa, el paciente no se bloquea ni se destruye ([ADR 0039](../adr/0039-supresion-de-pacientes-al-vencer-la-conservacion.md)).

### `erasure`

`null`, o la constancia del bloqueo al vencer la conservación: `id`, `patientId`, `legalBasis`, `lastCareDate`, `retentionYears`, `eligibleFrom`, `blockedAt`, `blockedBy`, `blockingMonths`, `destroyedAt` y `destroyedBy`. Solo identificadores y fechas.

### `documents`

Lista, del más antiguo al más reciente: todos los documentos del paciente, clínicos o administrativos, en cuarentena o dados de baja ([ADR 0033](../adr/0033-subida-segura-de-documentos.md)). Cada documento: `id`, `category`, `originalName` (descifrado), `mediaType`, `sizeBytes`, `scanStatus`, `scannedAt`, `createdAt`, `createdBy`, `deletedAt` y `deletionReason` (los dos últimos, si se dio de baja).

Solo es el registro: los ficheros no van en el JSON, ni tampoco la clave de almacenamiento ni el resumen del contenido, que son referencias internas de la clínica.

### `appointments`

Lista, por hora de inicio: todas las citas del paciente, también las canceladas y las no presentadas ([ADR 0037](../adr/0037-citas-sin-solapes.md)). Cada cita: `id`, `startsAt`, `endsAt`, `status`, `visitType`, `reason` y `notes` (descifrados), `practitionerRoleId`, `locationId` (`null` si no tiene gabinete), `createdAt`, `createdBy` y `updatedAt`. Además:

- `specialCase`: `null`, o el motivo (descifrado) por el que se marcó como caso especial, con `reason`, `markedBy` y `markedAt` ([ADR 0038](../adr/0038-casos-especiales-y-eventos-de-citas.md)).
- `statusHistory`: todos los estados que ha tenido, del más antiguo al más reciente, con `fromStatus` (`null` al crear la cita), `toStatus`, `changedAt` y `changedBy`.

## Módulos nuevos

Cada módulo que guarde datos de un paciente aporta su sección implementando `app.dentasoft.patients.PatientDataExportSection`, con las tablas que cubre. `PatientExportCoverageTests` busca en el esquema las tablas con `patient_id`, y las que dependen de ellas, y falla si alguna no está cubierta.

Al añadir una sección, actualiza este documento.
