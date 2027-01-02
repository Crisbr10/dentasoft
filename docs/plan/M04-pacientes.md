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

- **Estado**: hecho
- **Depende de**: M04-T02
- **Descripción**: baja lógica del paciente (nunca borrado físico), regla de conservación documentada (mínimo 5 años desde la última asistencia según la Ley 41/2002, ajustable por comunidad) y exportación de los datos del paciente en JSON.
- **Nota (de M04-T03)**: si la baja del paciente marca también sus antecedentes o alergias, cada cambio pasa por `ClinicalHistoryRecorder`: la base de datos rechaza un `UPDATE` de `medical_history` o `allergy` sin su copia (V019, ADR 0027). La exportación incluye el historial de cambios (`GET …/clinical/history`).
- **Nota (M04-T05)**: la baja es reversible y no toca nada más: contactos, antecedentes, alergias y consentimientos quedan tal cual. Cada baja o reactivación deja una fila con su motivo, de una lista cerrada, en `patient_status_change` (solo inserción; un trigger la exige, V021). Dan de baja `ADMIN_CLINICA` y `RECEPCION`; reactiva solo `ADMIN_CLINICA`, que es el único que ve a los pacientes de baja (filtro `status` de la búsqueda). Para los demás roles, todos sus endpoints responden 404. El plazo de conservación es de la clínica (`retention_years`, nunca menos de 5) y `GET …/retention` calcula desde qué fecha se podría borrar; esta tarea no borra nada (M04-T08). La exportación (`GET …/export`) exige `ADMIN_CLINICA` y además `ODONTOLOGO` o `HIGIENISTA`, se descarga sin guardarse y se audita como `PATIENT_EXPORT`. Ver el [ADR 0029](../adr/0029-baja-conservacion-y-exportacion-de-pacientes.md).
- **Criterios de aceptación**:
  - [x] Un paciente dado de baja no aparece en búsquedas normales pero sí para el administrador
  - [x] La exportación incluye todos los módulos que ya existan

### M04-T06 · Pantallas de pacientes

- **Estado**: hecho
- **Depende de**: M04-T02, M02-T07
- **Descripción**: listado con búsqueda y filtros, alta y edición, y ficha con pestañas (datos, antecedentes y alergias, consentimientos; y huecos preparados para documentos, citas, odontograma y planes). M00-T30 quitó los huecos: cada pestaña llega con su tarea (citas, M06-T09; odontograma, M09-T06; planes, M10-T05).
- **Nota (de M04-T03)**: la pestaña de alergias muestra el estado (`UNKNOWN` se ve como aviso «no consta», distinto de «sin alergias conocidas»), la acción de confirmar «sin alergias conocidas», la retirada con su motivo (corregir una sustancia es retirarla como registrada por error y crear otra) y el historial de cambios. Las alergias graves y las de gravedad desconocida se destacan.
- **Nota (de M04-T05)**: la ficha ofrece «Dar de baja» con un motivo de la lista cerrada (`ADMIN_CLINICA` y `RECEPCION`). El listado del administrador tiene el filtro de estado (activos, de baja, todos), y desde la ficha de un paciente de baja puede reactivarlo con su motivo. Un alta con el documento de un paciente de baja responde 409: el aviso pide al administrador que lo reactive.
- **Nota (#296)**: salir del alta o de la ficha con cambios sin guardar pregunta antes, también al pasar a otra ficha con el buscador. Con un guardado en curso se espera a su resultado; si se sale sin esperar y falla, un aviso lo dice en cualquier pantalla. Ver «Salir con algo sin guardar» en `DESIGN.md`.
- **Nota (#302)**: con el paciente de baja, la ficha no pide sus datos clínicos y dice que no están disponibles; al reactivarlo se cargan solos. La baja no empieza, ni se envía, mientras haya cambios sin guardar o guardándose en la ficha: un aviso dice en qué apartados.
- **Criterios de aceptación**:
  - [x] Alerta visible de alergias graves en la cabecera de la ficha
  - [x] Formularios accesibles (teclado, etiquetas) y textos con Transloco

### M04-T07 · Privacidad y RGPD de la clínica

- **Estado**: hecho
- **Depende de**: M04-T04, M02-T09
- **Descripción**: sección «Privacidad y RGPD» del apartado de Configuración: textos legales de la clínica (información de privacidad para pacientes), finalidades de consentimiento disponibles, plazo de conservación aplicable y acceso a la exportación de datos de un paciente.
- **Nota (de M04-T04)**: la tabla `consent_text` (versión, fecha e idioma por finalidad) y su endpoint mínimo (`/api/v1/clinic/consent-texts`) ya existen, y cada consentimiento guarda la versión aceptada. Esta tarea añade la pantalla y la elección de finalidades de la lista cerrada `ContactPurpose` (ADR 0028).
- **Nota (de M04-T05)**: el plazo ya se guarda en `clinic_settings.retention_years` y se edita con `PUT /api/v1/clinic/settings`, que también devuelve el mínimo de la plataforma. La pantalla muestra junto al plazo un aviso visible: hay que comprobar la normativa de la comunidad autónoma (la ley estatal fija un mínimo de 5 años y algunas comunidades exigen más, como Cataluña con 15). El acceso a la exportación lo tiene solo quien sea `ADMIN_CLINICA` y además `ODONTOLOGO` o `HIGIENISTA` (ADR 0029).
- **Nota (hecha)**: la sección está en `frontend/src/app/features/privacy/` y solo la ve `ADMIN_CLINICA`.
  - Textos legales: una versión publicada no se edita nunca; corregirla es publicar la siguiente, tras una vista previa y una confirmación. El texto se muestra como texto plano, nunca como HTML.
  - Finalidades: la tabla `consent_purpose_setting` (V024) guarda las que la clínica deja de ofrecer. Una finalidad no ofrecida no se puede conceder (409 `purpose-not-offered`), `ContactConsents` responde `PURPOSE_DISABLED` sin borrar nada y se puede seguir revocando; al volver a ofrecerla vuelven a valer los consentimientos no revocados ([ADR 0031](../adr/0031-finalidades-de-consentimiento-que-ofrece-la-clinica.md)).
  - Plazo: aviso de la normativa autonómica siempre visible; bajarlo pide confirmación y volver al mínimo usa `POST /settings/retention-reset`.
  - Exportación: solo `ADMIN_CLINICA` con rol clínico; busca al paciente, confirma con el aviso de datos de salud y canal seguro y descarga el fichero sin guardarlo en el navegador.
  - La cláusula informativa general para pacientes queda en M04-T09, requisito de M13-T07.
- **Criterios de aceptación**:
  - [x] Los textos legales tienen versión y fecha, y el consentimiento guarda qué versión aceptó el paciente
  - [x] El plazo de conservación no puede ser inferior al mínimo legal configurado por la plataforma

### M04-T08 · Borrado o anonimización al vencer la conservación

- **Estado**: hecho
- **Depende de**: M04-T05, M06-T02
- **Descripción**: decidir y aplicar qué se hace con los datos de un paciente cuando vence su plazo de conservación (`eligibleFrom`, M04-T05): borrado o anonimización, sus excepciones (por ejemplo, una reclamación abierta) y quién lo confirma. Nada se borra sin una confirmación explícita.
- **Nota (de M04-T05)**: la fecha se calcula desde la última asistencia. La última asistencia es la más reciente entre el último cambio clínico, el alta del paciente y, desde M06-T02, sus citas atendidas (`APPOINTMENT_ATTENDED`). Ver el [ADR 0029](../adr/0029-baja-conservacion-y-exportacion-de-pacientes.md).
- **Nota (hecha)**: supresión en dos fases, sin anonimización ni copia archivada ([ADR 0039](../adr/0039-supresion-de-pacientes-al-vencer-la-conservacion.md)).
  - Bloqueo: `ADMIN_CLINICA` confirma sobre la lista de elegibles (`eligibleFrom` alcanzado, sin citas futuras ni retención legal activa). El paciente se da de baja y desaparece de todas las rutas, búsquedas, exportaciones y eventos.
  - Destrucción: pasado el plazo de bloqueo de la clínica (sin valor por defecto, pendiente del abogado), `ADMIN_CLINICA` la confirma. `destroy_patient` borra sus filas, se borran sus ficheros de S3 con todas sus versiones, y queda una constancia sin datos personales en la base y en el bucket.
  - Retenciones legales por paciente con motivo obligatorio: mientras haya una activa, no se bloquea ni se destruye. Un paciente bloqueado solo se exporta con la exportación legal (`ADMIN_CLINICA`, con motivo y auditada).
  - Conservación mínima de 15 años; la distinción de Cataluña (15 y 5 años según el documento) queda pendiente del abogado.
  - Tras restaurar una copia, `infra/staging/reaplicar-destrucciones.sh` reaplica las destrucciones (ver `docs/operaciones/copias-y-monitorizacion.md`).
  - Pantallas en «Privacidad y RGPD» y pestaña «Retención legal» en la ficha del paciente.
- **Criterios de aceptación**:
  - [x] Ningún dato se borra ni se anonimiza antes de `eligibleFrom`
  - [x] Cada borrado o anonimización queda auditado y es comprobable

### M04-T09 · Cláusula informativa de privacidad para pacientes

- **Estado**: aplazado
- **Depende de**: M04-T07
- **Descripción**: texto legal general de la clínica con la información que exige el artículo 13 del RGPD (responsable, finalidades y base jurídica del tratamiento de los datos de salud, plazo de conservación, derechos y cómo ejercerlos), que no depende de ninguna finalidad de consentimiento. Tiene versión y es de solo inserción como `consent_text` (ADR 0028), se publica desde la sección «Privacidad y RGPD» (M04-T07) y queda constancia de qué versión se informó a cada paciente y cuándo.
- **Nota**: **tiene que estar hecha antes de atender a pacientes reales**. Informar al paciente del tratamiento de sus datos es obligatorio aunque no haya ningún consentimiento que pedir.
- **Nota (aplazada, 2026-12-07)**: sale de M04-T07, que solo cubre los textos de cada finalidad de consentimiento. Se hará con M13, antes de cargar datos reales y nunca después. Para que no se quede atrás, M13-T07 «Puesta en marcha de la primera clínica» depende de esta tarea. El issue #219 sigue abierto.
- **Criterios de aceptación**:
  - [ ] El texto tiene versión y fecha, y una versión publicada no se edita
  - [ ] Consta qué versión se informó a cada paciente y cuándo

### M04-T10 · Baja de un paciente con citas pendientes

- **Estado**: hecho
- **Depende de**: M04-T05, M06-T02
- **Descripción**: hoy dar de baja a un paciente (`Patients.deactivate`) no mira sus citas: las futuras siguen activas y ocupando su hueco, y solo `ADMIN_CLINICA` ve de quién son. La baja debe avisar de ellas y resolverlas, para que no queden citas pendientes de pacientes de baja.
- **Criterios de aceptación**:
  - [x] Dar de baja a un paciente con citas futuras activas avisa de cuántas tiene y de cuándo son, y no lo da de baja sin resolverlas
  - [x] Después de la baja no queda ninguna cita futura activa del paciente; las ya atendidas, canceladas o no presentadas no cambian
  - [x] Cada cita anulada deja su fila en `appointment_status_history` y publica `AppointmentCancelled`, como cualquier otra
  - [x] Si la baja anula las citas, todo va en la misma transacción: o se hacen las dos cosas o ninguna
  - [x] Dar una cita a la vez que se da de baja al paciente no deja una cita activa, con su test
  - [x] Las citas futuras de pacientes que ya estaban de baja se detectan y se decide qué hacer con ellas
  - [x] Reactivar al paciente no recupera las citas anuladas, y la pantalla lo dice antes de confirmar
- **Decidido (2026-12-27)**: la baja las anula todas al confirmar, y con una cita en `ARRIVED` o `IN_PROGRESS` se rechaza. Ver el [ADR 0043](../adr/0043-baja-de-un-paciente-con-citas.md).
- **Entrega en 2 PR**: el primero, la baja con su aviso. El segundo, los pacientes que ya estaban de baja con citas futuras: `ADMIN_CLINICA` ve un aviso en el listado de pacientes y resuelve cada ficha (reactivar o anular sus citas). Nada se anula solo ni en una migración. El segundo guarda también el origen de cada anulación en el historial (V034).
- **Nota**: `scheduling` ya depende de `patients`, así que `patients` declara la interfaz y `scheduling` la implementa, como `PatientAttendances` (ADR 0038). `PatientAttendances.hasUpcoming` ya dice si hay citas futuras activas; hoy solo lo usa el bloqueo de M04-T08.
