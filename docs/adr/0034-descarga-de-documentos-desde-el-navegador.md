# 0034 — Descarga de documentos desde el navegador

Fecha: 2026-12-11 · Estado: aceptada

Completa los ADR [0032](0032-almacenamiento-de-documentos-en-s3.md) (almacenamiento) y [0033](0033-subida-segura-de-documentos.md) (subida).

## Contexto

En M05-T03, el navegador descarga los documentos del paciente directamente del almacenamiento, con una URL firmada que emite el backend. Para eso hay que decidir tres cosas:

- qué comprueba el backend antes de firmar;
- qué se audita;
- cómo llega el navegador a SeaweedFS en el entorno de pruebas.

SeaweedFS está en la red interna `storage`. Sus puertos de máster, volumen y filer no tienen autenticación ([ADR 0007](0007-s3-local-seaweedfs.md)): quien llegue a ellos puede leer o borrar volúmenes sin pasar por la API de S3.

## Decisión

### En el backend

- **`POST /api/v1/clinic/patients/{patientId}/documents/{documentId}/download-url`**, con `disposition=ATTACHMENT|INLINE`. Por defecto es `ATTACHMENT`. Es un POST porque deja una fila de auditoría y su respuesta no debe guardarse en caché ni pedirse por adelantado.
- **Solo se firma un documento limpio que el usuario puede ver**: `CLEAN`, no dado de baja, de un paciente en uso de la clínica activa y de una categoría que su rol ve. Las categorías clínicas solo las ven `ODONTOLOGO` e `HIGIENISTA`, como en el listado.
  - Cualquier otro caso es un 404 sin URL: no existe, es de otra clínica o de otro paciente, está dado de baja o en cuarentena (`INFECTED`, `SCAN_FAILED`), o el rol no ve su categoría. Así no se distingue que el documento existe.
  - `PENDING_SCAN` es un 409: el documento ya sale en el listado, así que decirlo no revela nada.
- **Nombre neutro**: la categoría (de `messages.properties`) y el día de subida en la zona horaria de la clínica, por ejemplo `radiografia-2026-12-07.pdf`. Nunca es el nombre original.
- **`INLINE`** es para el visor (M05-T05). Hoy todos los tipos admitidos son imágenes o PDF. Un tipo que el navegador no puede mostrar, como DICOM (M05-T07), tendrá que rechazarlo.
- **Duración**: 2 minutos por defecto y 5 como máximo (`DENTASOFT_S3_DOWNLOAD_URL_TTL`). La aplicación no arranca con más.
- **Límite**: 120 URL por minuto y usuario (`dentasoft.documents.download-urls-per-minute`, con `Quotas`, como las subidas). Por encima, 429 con `Retry-After`.
- **Se audita la emisión de cada URL, no la descarga.**
  - Cada URL emitida deja una fila `READ` de `DOCUMENT_DOWNLOAD_URL`, con el documento como entidad, quién la pidió y cuándo. No guarda el nombre del fichero ni datos del paciente.
  - SeaweedFS no avisa al backend cuando se usa una URL, y una URL vale para cualquier número de descargas hasta que caduca. El registro dice quién pudo descargar el documento y cuándo, no cuántas veces lo hizo.

### En el entorno de pruebas

- **Un subdominio propio**, `DENTASOFT_S3_PUBLIC_ENDPOINT`. El backend firma las URL para él, y `generar-env.sh` lo pide con `--url-almacenamiento`. El proxy le pone TLS como a los otros tres nombres y lo reenvía a `storage-relay`.
- **`storage-relay`**: un Caddy con la misma imagen que el proxy, entre el proxy y SeaweedFS (`infra/staging/Caddyfile.almacenamiento`).
  - Es el único que está en la red `storage` además del backend. El proxy, que da a la red de casa, solo llega a él, por la red interna `storage-relay`.
  - No publica ningún puerto. Su sistema de ficheros es de solo lectura, y solo `/data` es escribible (tmpfs de 1 MB, para los bloqueos de Caddy). No tiene capacidades ni privilegios nuevos, y su límite de memoria es de 32 MB.
- **El relé deja pasar una sola cosa**:
  - un GET de un objeto `/{bucket}/{uuid}/patients/{uuid}/{uuid}`;
  - con exactamente la consulta que escribe el firmador del backend, en su orden y cada parámetro una vez: `response-content-disposition`, `response-content-type` (JPEG, PNG o PDF) y los seis `X-Amz-*`;
  - con `X-Amz-Expires` de 300 como máximo.

  Todo lo demás recibe un 404 sin llegar a SeaweedFS: listar el bucket, PUT, DELETE, HEAD, otro bucket, otra operación de S3 sobre la clave (`?acl`, `?tagging`), un parámetro de más, de menos o repetido. La firma la comprueba SeaweedFS: el relé solo asegura que no se le puede pedir otra cosa.
- **No se permite HEAD**: el método forma parte de la firma, así que una URL de GET nunca vale para HEAD.
- **`Host` sin cambios**: el proxy y el relé lo pasan tal cual, porque forma parte de la firma. El relé quita las cabeceras `X-Forwarded-*` antes de SeaweedFS.
- **Cabeceras de la descarga**, las añade el relé:
  - en todas: `Referrer-Policy: no-referrer`, `X-Content-Type-Options: nosniff` y `Cache-Control: private, no-store`;
  - solo en las imágenes: `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; sandbox`. Un PDF no la lleva, porque el visor del navegador tiene que ejecutarse. Lo hace en el origen del almacenamiento, que no tiene cookies ni sesión.
  - `Content-Disposition` viaja firmada en la URL: ningún proxy la escribe.
- **Ninguna firma en los logs**: el proxy y el relé quitan `X-Amz-Signature` y `X-Amz-Credential` de la URI en sus registros de errores. El relé también quita `Referer`. Ninguno de los dos tiene registros de acceso.

## Consecuencias

- **Si el SDK cambia lo que firma, falla un test, no el entorno**. Por ejemplo, si una versión nueva añade `x-id=GetObject` o cambia el orden. `StorageRelayTests` descarga, a través del `Caddyfile` real del relé y con un SeaweedFS real, una URL emitida por el backend. Hoy (AWS SDK v2 de `pom.xml`) no se añade `x-id`.
- **Un tipo nuevo o una clave sin paciente necesitan cambiar el relé**. DICOM (M05-T07) y el logo de la clínica (M05-T06), cuya clave no lleva paciente, tendrán que ampliar su patrón.
- **La CSP del frontend no cambia en esta tarea**. Descargar un adjunto es una navegación, y la CSP no la limita. El visor (M05-T05) abrirá `img-src` y `frame-src` solo al origen de las descargas.
- **Un entorno con `DENTASOFT_S3_DOWNLOAD_URL_TTL` por encima de 5 minutos ya no arranca**. Antes se admitían 15. Ni el entorno de pruebas ni el e2e la fijan.
- **Un contenedor más**, de 32 MB.
- **No hay versión de producción todavía**. Cuando se elija proveedor (M13), el navegador llegará directamente a su API pública de S3, y `DENTASOFT_S3_PUBLIC_ENDPOINT` apuntará a ella o quedará vacía. Las comprobaciones del backend y la auditoría no cambian.

## Alternativas descartadas

- **Meter el proxy en la red `storage`**: quien lo comprometiera alcanzaría los puertos de SeaweedFS sin autenticación.
- **Que el backend sirva el contenido**: cada descarga ocuparía un hilo y una conexión del backend durante toda la transferencia. Además, contradice el ADR 0032, que sirve desde S3.
- **Filtrar solo por la presencia de `X-Amz-Signature`**: dejaría pasar otras operaciones de S3 sobre la misma clave y parámetros repetidos.
- **Auditar la descarga en lugar de la emisión**: el backend no la ve. Habría que leer los registros de acceso del almacenamiento, que llevarían la URL firmada.
- **Una CSP con `sandbox` también en los PDF**: Chrome no muestra un PDF con esa directiva.
