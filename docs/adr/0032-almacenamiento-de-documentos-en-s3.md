# 0032 — Almacenamiento de documentos en S3

Fecha: 2026-12-07 · Estado: aceptada

Completa el [ADR 0007](0007-s3-local-seaweedfs.md), que eligió SeaweedFS como S3 local.

## Contexto

Los documentos del paciente (radiografías, fotos, consentimientos, informes) son datos de salud. Su contenido va a un almacenamiento compatible con S3: SeaweedFS en local y en el entorno de pruebas, y Hetzner, OVHcloud o Amazon S3 más adelante. M05-T01 define cómo habla el backend con él. La subida desde la API (M05-T02) y la descarga (M05-T03) lo usan.

Hay que decidir cómo se nombran los objetos, cómo se protegen en reposo y al descargarlos, qué se comprueba al subirlos, qué se borra y qué nunca llega a los logs.

## Decisión

- **Una interfaz, `documents.DocumentStorage`**, con una implementación sobre AWS SDK v2 (`S3DocumentStorage`). Ofrece tres operaciones: guardar (`store`), leer (`open`) y firmar una URL de descarga (`downloadUrl`).
- **Cambiar de proveedor es cambiar variables**:
  - `DENTASOFT_S3_ENDPOINT` vacío apunta a Amazon S3 de la región. Con una URL, apunta a cualquier otro proveedor.
  - `DENTASOFT_S3_PATH_STYLE` vale `true` por defecto, porque SeaweedFS lo necesita.
  - Los checksums automáticos del SDK solo se envían cuando la operación los exige, porque varios servicios compatibles con S3 rechazan los que el SDK añade por defecto.
- **Claves de objeto**:
  - Formato: `{tenant_id}/patients/{patient_id}/{document_id}`, solo con identificadores. Nunca llevan el nombre del fichero ni datos del paciente.
  - Desde M04-T08, la destrucción de un paciente borra todo lo que hay bajo `{tenant_id}/patients/{patient_id}/`, con todas sus versiones, y escribe su constancia en `{tenant_id}/erasures/{erasure_id}.json`, solo con identificadores y fechas ([ADR 0039](0039-supresion-de-pacientes-al-vencer-la-conservacion.md)).
  - Solo se crean con `StorageKey.forDocument(patientId, documentId)`, y la clínica sale del `TenantContext`. No se pueden escribir como texto.
  - Cada operación rechaza una clave de otra clínica que la activa.
- **Bucket privado y cifrado en reposo**:
  - El backend nunca escribe ACL ni políticas del bucket. Una petición sin firma recibe `403`.
  - Cada subida pide `x-amz-server-side-encryption: AES256` (SSE-S3) y falla si el almacenamiento no confirma el cifrado.
  - En SeaweedFS, el cifrado necesita una clave maestra: `DENTASOFT_S3_SSE_KEK`, de 64 dígitos hexadecimales. Compose se la pasa como `WEED_S3_SSE_KEK` ([wiki de SeaweedFS](https://github.com/seaweedfs/seaweedfs/wiki/Server-Side-Encryption)). Sin ella, SeaweedFS rechaza las subidas cifradas.
- **La clave maestra es un secreto que no se puede reponer**:
  - En el entorno de pruebas la genera `generar-env.sh`, que nunca la cambia, y `desplegar.sh` no despliega sin ella o con un formato incorrecto.
  - No va en ninguna copia, como las claves `DENTASOFT_CRYPTO_*` (ADR 0026). Se guarda en el gestor de contraseñas.
  - Sin ella, los documentos guardados no se pueden leer. Es una deducción del cifrado de sobre (la clave maestra protege la clave de cada objeto): la documentación de SeaweedFS no lo dice expresamente.
- **Subida por flujo**:
  - El contenido pasa del flujo de entrada a S3 sin cargarse en memoria ni en disco. El llamante declara el tamaño exacto.
  - Se rechaza antes de leer nada si el tamaño es mayor que `DENTASOFT_S3_MAX_OBJECT_SIZE` (100 MB por defecto, como máximo 5 GB, el límite de una subida simple de S3). Cada tipo de subida fija después su propio límite, más bajo.
  - Si el contenido tiene más o menos bytes que los declarados, la subida se corta y no se guarda nada.
  - Un documento vacío se rechaza.
  - El SHA-256 se calcula mientras se envía y se manda también a S3 (`x-amz-checksum-sha256`). S3 rechaza la subida si no coincide, y lo guarda con el objeto.
  - `store` devuelve el SHA-256 para guardarlo en `document.sha256` (M05-T02).
  - Un contenido guardado nunca se sustituye: la subida lleva `If-None-Match: *`, y una clave ya ocupada recibe `412`.
- **URL firmadas solo de descarga**:
  - Solo se firma `GetObject`. No hay URL de subida.
  - Duran `DENTASOFT_S3_DOWNLOAD_URL_TTL`: 2 minutos por defecto y como máximo 5 (M05-T03; antes, 5 y 15). La aplicación no arranca con más.
  - El nombre de descarga (`response-content-disposition`, como adjunto) y el tipo (`response-content-type`) van en la consulta firmada. Si se cambian, la URL deja de valer.
  - Se firman para `DENTASOFT_S3_PUBLIC_ENDPOINT`, la dirección desde la que el navegador llega a S3, porque el host forma parte de la firma. Si está vacía, se usa `DENTASOFT_S3_ENDPOINT`.
  - En local, las dos son `http://localhost:8333`. En el entorno de pruebas, SeaweedFS está en una red interna y el navegador no llega: M05-T03 decide cómo llega la descarga.
- **El nombre de descarga es siempre neutro y generado, nunca el original del fichero**:
  - Se compone del tipo de documento y la fecha, por ejemplo `radiografia-2026-12-07.jpg`.
  - El nombre original puede llevar el nombre del paciente. En la URL quedaría en el historial del navegador, en los registros de acceso del proveedor y en cualquier proxy.
  - `downloadUrl` solo acepta letras y dígitos ASCII, `.`, `-` y `_`, hasta 100 caracteres. M05-T03 genera el nombre con esta regla.
- **Nada se borra aquí**:
  - `DocumentStorage` no tiene ninguna operación de borrado.
  - Dar de baja un documento es un borrado lógico en sus metadatos (`document.deleted_at`, M05-T02). El contenido se queda como está, y el documento deja de servirse.
  - Borrar el contenido de verdad es otra operación, que solo llegará con el fin del plazo de conservación (M04-T08).
  - No se usan los marcadores de borrado de S3: dependen de que el bucket tenga versionado, y sin él borran de verdad.
- **Ni credenciales ni URL firmadas en los logs**:
  - `S3StorageProperties` y `DownloadUrl` no las muestran en su `toString()`, y los errores nombran la clave del objeto, nunca la URL.
  - `SqlLoggingConfigurationTests` falla si un `application*.yml` activa los loggers de `software.amazon.awssdk` o de `org.apache.hc.client5.http`, que escriben peticiones, firmas y el contenido.

## Consecuencias

- Una URL firmada lleva el identificador de la clave de acceso (`X-Amz-Credential`), como cualquier URL firmada de S3. No es el secreto, pero dice qué cuenta firma.
- La subida no se reintenta a mitad: el SDK no puede volver a leer un flujo de entrada. Si falla, la repite el llamante.
- Una subida cuyo cifrado no se confirma deja un objeto sin fila en `document`. No se puede usar, y lo limpiará el borrado físico (M04-T08).
- El SDK reintenta solo los contenidos pequeños, que puede guardar en memoria. Si S3 guarda uno y se pierde su respuesta, el reintento recibe `412` y `store` falla aunque el contenido esté guardado. El llamante vuelve a subirlo con un documento nuevo (M05-T02), y el objeto anterior queda sin fila hasta el borrado físico (M04-T08).
- Al elegir proveedor (M13), hay que comprobar que admite SSE-S3 e `If-None-Match` en `PutObject`. Si no los admite, las subidas fallan en lugar de guardar sin cifrar o sobrescribir.
- SeaweedFS aún no está en las copias del entorno de pruebas. Cuando entre (M05-T02), restaurar exigirá también `DENTASOFT_S3_SSE_KEK`.
- Probado con la imagen de SeaweedFS fijada en `infra/.env.example`, en `S3DocumentStorageTests`. Cubre:
  - el cifrado: el contenido no aparece en los ficheros de SeaweedFS, y el mismo contenido sin cifrar sí aparece;
  - el SHA-256 guardado;
  - el `412` al sobrescribir;
  - el `403` sin firma, con la URL caducada, con el nombre o el tipo cambiados y con otro método.

## Alternativas descartadas

- **El nombre original del fichero en la clave o en la descarga**: expone datos del paciente en el almacenamiento, en las URL y en los registros de acceso.
- **Borrado con marcador de S3**: depende del versionado del bucket.
- **URL firmadas de subida**: el backend tiene que ver el contenido para comprobar su tipo real y analizarlo (M05-T02).
- **Cifrar en el backend antes de subir**: duplicaría la gestión de claves de ADR 0026 para ficheros grandes y no dejaría servir la descarga directamente desde S3.
- **Cifrado de volumen de SeaweedFS (`-encryptVolumeData`)**: solo existe en SeaweedFS. Con SSE-S3, el mismo código vale para cualquier proveedor.
- **Guardar el contenido en memoria o en un fichero temporal para calcular el SHA-256 antes de subir**: el flujo con checksum enviado al final evita las dos cosas.
