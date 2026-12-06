# M04 · Pacientes

**Objetivo**: gestionar la ficha completa del paciente con sus antecedentes, alergias y consentimientos, protegiendo los datos sensibles y registrando quién accede.
**Depende de**: M02
**Paquete backend**: `patients` · **Frontend**: `features/patients`
**FHIR**: Patient, AllergyIntolerance, Consent

## Modelo de datos

| Tabla | Campos principales |
| --- | --- |
| `patient` | `tenant_id`, `record_number` (nº de historia por clínica), nombre y apellidos, `birth_date`, `sex`, `national_id` (cifrado) + `national_id_hash` (búsqueda), contacto, dirección, `preferred_language`, `deleted_at` |
| `patient_contact` | `tenant_id`, `patient_id`, tipo (tutor, familiar, emergencia), nombre, teléfono |
| `medical_history` | `tenant_id`, `patient_id`, antecedentes, medicación, observaciones (cifrados), `updated_by` |
| `allergy` | `tenant_id`, `patient_id`, sustancia, gravedad, notas (cifradas) |
| `consent_text` | `tenant_id`, `purpose`, `language`, `version`, `body`, `created_at` (solo inserción; ADR 0028) |
| `consent_record` | `tenant_id`, `patient_id`, `purpose` (recordatorios de citas, avisos, publicidad), `channel` (email, WhatsApp, SMS), `action` (concesión o revocación), `obtained_via`, `consent_text_id`, `representative_contact_id`, `evidence_document_id`, `sequence` (solo inserción; ADR 0028) |

## Tareas

### M04-T01 · Modelo de pacientes y cifrado de campos

- **Estado**: hecho
- **Depende de**: M01-T04, M02-T04
- **Descripción**: migraciones con RLS, entidades y conversor JPA de cifrado AES-GCM para campos sensibles (clave por variable de entorno, con versión de clave para poder rotarla) e índice ciego (HMAC) para buscar por DNI/NIE.
- **Criterios de aceptación**:
  - [x] En la base de datos, los campos sensibles no se leen en claro
  - [x] Buscar por DNI funciona sin descifrar toda la tabla
  - [x] Test de aislamiento entre clínicas

### M04-T02 · API de pacientes y búsqueda

- **Estado**: hecho
- **Depende de**: M04-T01
- **Descripción**: alta, edición y consulta de pacientes con número de historia correlativo por clínica, y búsqueda paginada por nombre, teléfono, número de historia y DNI.
- **Criterios de aceptación**:
  - [x] Detección de posibles duplicados al dar de alta (mismo DNI o nombre + fecha de nacimiento)
  - [x] `RECEPCION` no ve antecedentes ni alergias detallados; `ODONTOLOGO` sí
  - [x] Validaciones (fechas, teléfono, email, DNI/NIE)
- **Notas**:
  - **Endpoints** (`/api/v1/clinic/patients`): `POST` (alta), `PUT /{id}` (edición, con `version`; 409 si cambió), `GET /{id}` (datos administrativos), `GET /{id}/clinical` (antecedentes y alergias, solo lectura), `POST /search` y `POST /duplicates`. La búsqueda y los duplicados van por `POST` para que nombres, teléfonos y documentos no viajen en la URL; en la URL solo van `page`, `size` (máximo 100) y `sort`.
  - **Permisos** (`Patients`, con `@PreAuthorize` y un DTO por vista): alta y edición, `ADMIN_CLINICA`, `RECEPCION`, `ODONTOLOGO` e `HIGIENISTA`; ficha administrativa y búsqueda, todos los roles; datos clínicos, solo `ODONTOLOGO` e `HIGIENISTA`. Un `ADMIN_CLINICA` que también es `ODONTOLOGO` los ve desde M02-T13 (#204), que permite varios roles por clínica.
  - **Número de historia**: contador por clínica (`patient_record_counter`, V017) incrementado en la misma transacción que el alta con `INSERT … ON CONFLICT DO UPDATE … RETURNING`. La fila queda bloqueada hasta el commit: dos altas a la vez nunca reciben el mismo número, y un alta que falla deshace el incremento, sin dejar huecos. `UNIQUE (tenant_id, record_number)` sigue como última defensa.
  - **Búsqueda**: el nombre, sin mayúsculas ni tildes (`name_search`), con cada palabra en cualquier posición y `%`, `_` y `\` escapados; el teléfono, solo dígitos y sin el prefijo español (`phone_search`); el número de historia y el DNI/NIE (por su índice ciego), por igualdad. Normalizado en Java, sin `unaccent` ni `pg_trgm`. Los pacientes dados de baja no aparecen.
  - **Duplicados**: mismo documento, o mismos nombres y fecha de nacimiento, solo en la clínica activa. Es un aviso: el alta nunca se rechaza por un duplicado.
  - **Validación**: DNI/NIE con su letra de control (`@SpanishPersonalId`; un CIF no vale), teléfono de 9 a 17 dígitos (`@PhoneNumber`), correo (`@StrictEmail`) y fecha de nacimiento no posterior a hoy en la zona horaria de la clínica ni anterior a 1900 (`@BirthDate`). Los mensajes están en `messages.properties` y los errores nombran el campo, nunca el valor enviado.
  - **Auditoría**: cada lectura de ficha (`PATIENT`) y de datos clínicos (`PATIENT_CLINICAL`), y cada búsqueda o comprobación de duplicados como lectura de lista, sin los términos buscados.

### M04-T03 · Antecedentes y alergias

- **Estado**: hecho
- **Depende de**: M04-T01
- **Descripción**: API para antecedentes médicos y alergias con historial de cambios.
- **Nota (M04-T03)**: cada cambio guarda una copia cifrada de la versión que deja, en tablas de solo inserción que la base de datos exige; «sin alergias conocidas» es una confirmación explícita, distinta de «no consta»; las alergias se retiran con un motivo de una lista cerrada y su sustancia no cambia. Solo `ODONTOLOGO` e `HIGIENISTA`. Otros módulos leen la alerta con `patients.AllergyAlerts`. Ver el [ADR 0027](../adr/0027-historial-clinico-con-copias-de-solo-insercion.md).
- **Criterios de aceptación**:
  - [x] Las alergias graves se exponen como alerta para el resto de módulos (odontograma, planes)
  - [x] Cada lectura y cambio queda en `audit_log`

### M04-T04 · Consentimientos RGPD

- **Estado**: hecho
- **Depende de**: M04-T01
- **Descripción**: registro de consentimientos por finalidad y canal, con fecha, revocación y enlace al documento firmado (M12); API pública del módulo para consultar «¿puedo escribirle por este canal para esto?».
- **Nota (M04-T04)**: se consienten **comunicaciones** (recordatorios de citas, avisos y publicidad, por email, WhatsApp o SMS), no el tratamiento de los datos de salud, cuya base es la asistencia sanitaria. Sin registro, la respuesta es «no». Concesiones y revocaciones solo se añaden; el estado es el último registro. Conceder: `ADMIN_CLINICA`, `ODONTOLOGO`, `HIGIENISTA` y `RECEPCION`; revocar, también `FACTURACION`. Un menor de 14 años necesita un representante (`GUARDIAN` del paciente), y sin fecha de nacimiento no se concede. Los textos legales versionados (`consent_text`) se publican con un endpoint mínimo para `ADMIN_CLINICA`. M07 consulta `patients.ContactConsents`. Ver el [ADR 0028](../adr/0028-consentimientos-de-comunicacion.md).
- **Criterios de aceptación**:
  - [x] Revocar un consentimiento corta los envíos de ese canal (verificado en M07): `ContactConsents` responde «no» desde que la revocación se confirma; M07 lo comprobará en sus envíos
  - [x] Historial completo de concesiones y revocaciones

### M04-T05 · Baja lógica, conservación y derecho de acceso

- **Estado**: pendiente
- **Depende de**: M04-T02
- **Descripción**: baja lógica del paciente (nunca borrado físico), regla de conservación documentada (mínimo 5 años desde la última asistencia según la Ley 41/2002, ajustable por comunidad) y exportación de los datos del paciente en JSON.
- **Nota (de M04-T03)**: si la baja del paciente marca también sus antecedentes o alergias, cada cambio pasa por `ClinicalHistoryRecorder`: la base de datos rechaza un `UPDATE` de `medical_history` o `allergy` sin su copia (V019, ADR 0027). La exportación incluye el historial de cambios (`GET …/clinical/history`).
- **Criterios de aceptación**:
  - [ ] Un paciente dado de baja no aparece en búsquedas normales pero sí para el administrador
  - [ ] La exportación incluye todos los módulos que ya existan

### M04-T06 · Pantallas de pacientes

- **Estado**: pendiente
- **Depende de**: M04-T02, M02-T07
- **Descripción**: listado con búsqueda y filtros, alta y edición, y ficha con pestañas (datos, antecedentes y alergias, consentimientos; y huecos preparados para documentos, citas, odontograma y planes).
- **Nota (de M04-T03)**: la pestaña de alergias muestra el estado (`UNKNOWN` se ve como aviso «no consta», distinto de «sin alergias conocidas»), la acción de confirmar «sin alergias conocidas», la retirada con su motivo (corregir una sustancia es retirarla como registrada por error y crear otra) y el historial de cambios. Las alergias graves y las de gravedad desconocida se destacan.
- **Criterios de aceptación**:
  - [ ] Alerta visible de alergias graves en la cabecera de la ficha
  - [ ] Formularios accesibles (teclado, etiquetas) y textos con Transloco

### M04-T07 · Privacidad y RGPD de la clínica

- **Estado**: pendiente
- **Depende de**: M04-T04, M02-T09
- **Descripción**: sección «Privacidad y RGPD» del apartado de Configuración: textos legales de la clínica (información de privacidad para pacientes), finalidades de consentimiento disponibles, plazo de conservación aplicable y acceso a la exportación de datos de un paciente.
- **Nota (de M04-T04)**: la tabla `consent_text` (versión, fecha e idioma por finalidad) y su endpoint mínimo (`/api/v1/clinic/consent-texts`) ya existen, y cada consentimiento guarda la versión aceptada. Esta tarea añade la pantalla y la elección de finalidades de la lista cerrada `ContactPurpose` (ADR 0028).
- **Criterios de aceptación**:
  - [ ] Los textos legales tienen versión y fecha, y el consentimiento guarda qué versión aceptó el paciente
  - [ ] El plazo de conservación no puede ser inferior al mínimo legal configurado por la plataforma
