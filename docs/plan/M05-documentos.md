# M05 · Documentos

**Objetivo**: guardar radiografías, fotos y documentos del paciente de forma segura y generar PDF reutilizables por otros módulos.
**Depende de**: M04
**Paquete backend**: `documents` · **Frontend**: `features/documents`
**FHIR**: DocumentReference

## Modelo de datos

| Tabla | Campos principales |
| --- | --- |
| `document` | `tenant_id`, `patient_id`, `category` (radiografía, foto, consentimiento, presupuesto, informe, otro), `storage_key`, `original_name`, `mime_type`, `size_bytes`, `sha256`, `scan_status` (pendiente, limpio, infectado), `uploaded_by`, `deleted_at` |

Clave de almacenamiento: `{tenant_id}/patients/{patient_id}/{document_id}`. El bucket es privado y con versionado.

**Copias**: las copias del entorno de pruebas (M03-T06, [ADR 0025](../adr/0025-copias-cifradas-y-monitorizacion-del-entorno-de-pruebas.md)) todavía no incluyen SeaweedFS. Añadirlo es M03-T10, aplazada hasta M13 y requisito de M13-T07. Los documentos van cifrados con la clave maestra `DENTASOFT_S3_SSE_KEK` ([ADR 0032](../adr/0032-almacenamiento-de-documentos-en-s3.md)), que no va en ninguna copia: restaurar SeaweedFS la exigirá, como `restaurar.sh` exige las claves `DENTASOFT_CRYPTO_*`.

## Tareas

### M05-T01 · Abstracción de almacenamiento S3

- **Estado**: hecho
- **Depende de**: M00-T03
- **Descripción**: interfaz `DocumentStorage` con implementación AWS SDK v2 (`endpointOverride`) que funciona con SeaweedFS (local, ADR 0007), Hetzner, OVHcloud o AWS; subida, descarga y URL firmada.
- **Nota (M05-T01)**: `DocumentStorage` no borra nada. El borrado lógico pasa a M05-T02 y el borrado físico es otra operación, solo para M04-T08. Claves solo con identificadores, bucket privado con cifrado SSE-S3 (clave maestra `DENTASOFT_S3_SSE_KEK`), subida por flujo con límite y SHA-256, y URL firmadas solo de descarga, de 5 minutos por defecto (15 como máximo), con el nombre y el tipo dentro de la firma. Ver el [ADR 0032](../adr/0032-almacenamiento-de-documentos-en-s3.md).
- **Criterios de aceptación**:
  - [x] Cambiar de proveedor es solo cambiar variables de entorno
  - [x] Test de integración con un S3 compatible en Testcontainers (SeaweedFS, la misma imagen que en local)

### M05-T02 · Subida segura

- **Estado**: hecho
- **Depende de**: M05-T01, M04-T01
- **Descripción**: subida con límite de tamaño, tipo real detectado con Apache Tika (lista blanca: imágenes, PDF, DICOM más adelante), huella SHA-256 y análisis con ClamAV; el documento no se puede descargar hasta estar `limpio`.
- **Nota (de M05-T01)**: esta tarea crea la tabla `document` y también su borrado lógico (`deleted_at`): un documento dado de baja deja de listarse y de servirse, pero su contenido se queda en el almacenamiento, porque `DocumentStorage` no borra nada. Guarda en `sha256` el que devuelve `DocumentStorage.store`. La clave sale de `StorageKey.forDocument(patientId, documentId)` ([ADR 0032](../adr/0032-almacenamiento-de-documentos-en-s3.md)).
- **Nota (M05-T02)**: subida con el contenido en bruto (sin multipart) y el nombre original cifrado; lista blanca JPEG, PNG y PDF (DICOM es M05-T07); estados `PENDING_SCAN`, `CLEAN`, `INFECTED` y `SCAN_FAILED`, con reintentos si ClamAV no responde; documentos clínicos solo para `ODONTOLOGO` e `HIGIENISTA`. Ver el [ADR 0033](../adr/0033-subida-segura-de-documentos.md).
- **Criterios de aceptación**:
  - [x] Un fichero renombrado (`.exe` como `.pdf`) se rechaza
  - [x] Un fichero de prueba EICAR queda como `infectado` y no se sirve
  - [x] Test de aislamiento entre clínicas

### M05-T03 · Descarga con URL firmada y auditoría

- **Estado**: hecho
- **Depende de**: M05-T02
- **Descripción**: el backend comprueba permisos y devuelve una URL firmada de pocos minutos; cada descarga queda en `audit_log`.
- **Nota (de M05-T01)**: el nombre de descarga es siempre neutro y generado, del tipo de documento y la fecha (`radiografia-2026-12-07.jpg`), nunca `original_name`: la URL firmada lo lleva dentro ([ADR 0032](../adr/0032-almacenamiento-de-documentos-en-s3.md)). En el entorno de pruebas el navegador no llega a SeaweedFS, que está en una red interna: esta tarea decide cómo llega la descarga y fija `DENTASOFT_S3_PUBLIC_ENDPOINT`.
- **Criterios de aceptación**:
  - [x] Una URL caducada no funciona
  - [x] Un usuario de otra clínica no obtiene URL

### M05-T04 · Servicio de generación de PDF

- **Estado**: hecho
- **Depende de**: M00-T02
- **Descripción**: plantillas Thymeleaf con los datos y la identidad visual de la clínica, convertidas a PDF con OpenHTMLtoPDF; textos desde ficheros de mensajes. Lo usan presupuestos (M11) y consentimientos (M12).
- **Nota (M05-T04)**: `PdfGenerator` genera PDF/A-2u con Noto Sans incrustada. Las plantillas solo salen de `templates/pdf/` y solo llegan a recursos de esa carpeta y al logo de la petición, que llega como bytes. Los valores se escriben siempre escapados, los metadatos no llevan datos del paciente y hay límites de tiempo, HTML, páginas y tamaño (`dentasoft.pdf.*`). Ver el [ADR 0035](../adr/0035-generacion-de-pdf.md).
- **Criterios de aceptación**:
  - [x] PDF/A o, como mínimo, fuentes incrustadas y metadatos correctos
  - [x] Plantilla de ejemplo con test de que se genera sin errores

### M05-T05 · Pantallas de documentos

- **Estado**: hecho
- **Depende de**: M05-T03, M04-T06
- **Descripción**: pestaña de documentos en la ficha del paciente con subida por arrastrar y soltar, filtros por categoría y visor de imágenes y PDF.
- **Nota (de M05-T03)**: el visor pide la URL con `disposition=INLINE` y muestra el documento desde el origen de las descargas (`DENTASOFT_S3_PUBLIC_ENDPOINT`). La CSP del frontend abre ese origen solo en `img-src` y `frame-src`, y nunca de forma general ([ADR 0034](../adr/0034-descarga-de-documentos-desde-el-navegador.md)). Si el visor necesita leer el PDF con `fetch` (pdf.js), harán falta también `connect-src` y CORS en el relé.
- **Criterios de aceptación**:
  - [x] Progreso de subida y estado del análisis visibles
  - [x] El visor no descarga el fichero completo de golpe si es grande

### M05-T06 · Logo de la clínica

- **Estado**: hecho
- **Depende de**: M05-T02, M05-T03, M01-T06
- **Nota (de M05-T03)**: el relé del entorno de pruebas solo deja pasar claves `{clínica}/patients/{paciente}/{documento}`. La clave del logo, sin paciente, necesita ampliar su patrón en `infra/staging/Caddyfile.almacenamiento` y sus casos en `infra/staging/probar.sh` ([ADR 0034](../adr/0034-descarga-de-documentos-desde-el-navegador.md)).
- **Nota (de M05-T04)**: el logo se valida con un máximo de ancho y alto en píxeles antes de guardarse, además del tamaño en bytes: una imagen pequeña en bytes con dimensiones enormes agota la memoria al decodificarla para el PDF. Llega al generador como bytes (`PdfRequest.logo`), nunca como URL ([ADR 0035](../adr/0035-generacion-de-pdf.md)).
- **Descripción**: `ADMIN_CLINICA` sube, sustituye y quita el logo de su clínica. Es un fichero subido como cualquier otro y pasa por los mismos controles que los documentos: límite de tamaño, tipo real con Apache Tika (solo imágenes), huella SHA-256 y análisis con ClamAV, y descarga solo con URL firmada. No es un documento del paciente: su clave de almacenamiento no lleva paciente. La pantalla de la clínica (M01-T10) lo muestra cuando exista.
- **Criterios de aceptación**:
  - [x] Un fichero que no es una imagen, aunque lo parezca por la extensión, se rechaza, y uno infectado no se sirve (`ClinicLogoUploadApiTests`, `LogoScanTests`)
  - [x] Test de aislamiento: una clínica no ve, sustituye ni quita el logo de otra (`ClinicLogoIsolationTests`, `ClinicLogoUploadApiTests`, `ClinicLogoDownloadTests`)
- **Nota (hecha)**: solo PNG y JPEG, 2 MB y 2000 × 2000 px leídos de la cabecera; primero ClamAV y después se vuelve a codificar como PNG sin metadatos; el logo anterior se usa hasta que el nuevo está limpio; quitarlo borra sus objetos; la URL firmada no se audita pero tiene límite. Ver [ADR 0036](../adr/0036-logo-de-la-clinica.md).

### M05-T07 · Radiografías en formato DICOM

- **Estado**: aplazado
- **Depende de**: M05-T03, M05-T05
- **Nota (aplazada, 2026-12-17)**: el tratamiento de los datos personales de la cabecera, el visor, el límite de tamaño y las vistas previas se deciden con ficheros de muestra, sin datos reales de pacientes, de los equipos de la primera clínica. Ninguna otra tarea depende de esta. Hay que revisarla antes de M13-T07 «Puesta en marcha de la primera clínica» si esa clínica trabaja con DICOM. El issue #224 sigue abierto.
- **Nota (de M05-T03)**: un DICOM no se puede mostrar en el navegador: la URL con `disposition=INLINE` se rechaza para él. El relé del entorno de pruebas solo deja pasar los tipos JPEG, PNG y PDF en `response-content-type`, así que hay que añadir `application/dicom` ([ADR 0034](../adr/0034-descarga-de-documentos-desde-el-navegador.md)).
- **Descripción**: aceptar ficheros DICOM (`application/dicom`), el formato de las radiografías de muchos equipos. M05-T02 los deja fuera de la lista blanca porque su cabecera lleva datos del paciente (nombre, fecha de nacimiento, identificador), necesitan un visor propio y sus estudios suelen pasar del límite de 20 MB. Esta tarea decide, en un ADR, qué se hace con las etiquetas con datos personales (conservarlas, cifrarlas o anonimizarlas), el visor, el límite de tamaño y si se generan vistas previas en JPEG o PNG.
- **Criterios de aceptación**:
  - [ ] Un DICOM válido se acepta por su contenido (Apache Tika) y pasa por el antivirus como el resto
  - [ ] Ningún dato personal de la cabecera DICOM llega a los logs ni a la clave del almacenamiento
