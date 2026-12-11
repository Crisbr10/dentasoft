# 0033 — Subida segura de documentos

Fecha: 2026-12-09 · Estado: aceptada

Completa el [ADR 0032](0032-almacenamiento-de-documentos-en-s3.md), que define cómo se guarda el contenido en S3.

## Contexto

M05-T02 deja subir documentos del paciente: radiografías, fotos, informes, consentimientos y presupuestos. Son datos de salud, y el fichero llega del navegador: su nombre, su extensión y su tipo declarado no son de fiar, y puede llevar código malicioso. Hay que decidir cómo llega el contenido, qué se comprueba y en qué orden, cuándo se puede servir, quién ve cada documento y qué pasa si algo falla a mitad.

## Decisión

### Cómo llega el contenido

- `POST /api/v1/clinic/patients/{patientId}/documents?category=…` con el contenido **en bruto** en el cuerpo, no en `multipart/form-data`.
  - Tomcat guarda cada parte de un multipart en un fichero temporal antes de que la vea el controlador: serían datos de salud sin cifrar en el disco del contenedor. Por eso el multipart está desactivado (`spring.servlet.multipart.enabled: false`): ningún endpoint lo usa.
- **El nombre original va en la cabecera `X-File-Name`**, codificado como en un URI (`encodeURIComponent`), nunca en la URL: la URL queda en los registros de acceso y en el historial.
  - Una cabecera solo lleva ASCII: el nombre se pasa a UTF-8 y cada byte que `encodeURIComponent` no deja tal cual va como `%XX`. «Radiografía Muñoz 1.jpg» llega como `Radiograf%C3%ADa%20Mu%C3%B1oz%201.jpg`, e «informe-😀.pdf», como `informe-%F0%9F%98%80.pdf`.
  - La decodificación es estricta (`UploadedFileName`): solo admite lo que escribe `encodeURIComponent` (letras y cifras ASCII, `- _ . ! ~ * ' ( )` y `%` con dos cifras hexadecimales), y los bytes tienen que ser UTF-8 válido. Un espacio o un `+` sin codificar, un carácter fuera de ASCII, un escape incompleto o bytes que no son UTF-8 (fuera de rango, una secuencia cortada, un surrogate, una forma demasiado larga) dan `400`. El nombre nunca se adivina ni se guarda con caracteres sustituidos (`U+FFFD`).
  - La CORS de la API permite `X-File-Name` por su nombre, sin comodines (`WebConfiguration`, #246): sin ella, el navegador rechaza el preflight y la subida no llega al backend.
- La cabecera `Content-Type` tiene que ser `application/octet-stream` (`415` si no): dice que el cuerpo es el fichero en bruto, y nunca se usa para decidir su tipo.

### Orden de las comprobaciones

1. Permiso por categoría (`@PreAuthorize`) y límite de peticiones: 20 subidas por minuto y usuario (`dentasoft.documents.uploads-per-minute`, `Quotas`). Al pasarlo, `429`. Las dos van antes de leer el cuerpo.
2. El paciente existe en la clínica activa y no está dado de baja (`404` si no).
3. `Content-Length` obligatorio (`411` sin él). Si supera `dentasoft.documents.max-size` (20 MB), `413` sin leer nada. Un cuerpo vacío, `400`. El nombre de `X-File-Name`, válido (`400` si falta o no lo es, sin repetirlo).
4. El cuerpo se lee como flujo, con el tamaño exacto anunciado: si llegan más o menos bytes, la subida se corta y no se guarda nada (`ExactLengthInputStream`, ADR 0032). Nunca se carga entero en memoria ni en disco.
5. **El tipo se decide por el contenido**: Apache Tika (`tika-core`, solo la detección por firmas, sin parsers) lee los primeros bytes del flujo, que después vuelve al principio. No recibe ni el nombre ni el `Content-Type`.
6. **Lista blanca cerrada**: `image/jpeg`, `image/png` y `application/pdf`. Cualquier otro tipo, `415`. SVG nunca: es XML y puede llevar código. DICOM queda para M05-T07.
7. `DocumentStorage.store` guarda el contenido cifrado, con la clave `StorageKey.forDocument(patientId, contentId)`, y devuelve el SHA-256, que se guarda en `document.sha256`.
8. Se inserta la fila de `document` en estado `PENDING_SCAN`. La respuesta es `201` con el documento.

Spring y el proxy aplican el mismo límite: `RequestSizeFilter` (1 MB para el resto de peticiones) deja pasar hasta `max-size` solo en la ruta de subida, y Caddy rechaza en el entorno de pruebas los cuerpos de más de 20 MiB (`request_body max_size 20MiB`: en Caddy, `20MB` serían 20 000 000 bytes, menos que los 20 MB de Spring).

### Estados y análisis con ClamAV

| Estado | Cuándo | Se sirve |
| --- | --- | --- |
| `PENDING_SCAN` | Al subirlo, y mientras ClamAV no responda | No |
| `CLEAN` | ClamAV responde `OK` | Sí |
| `INFECTED` | ClamAV encuentra una firma | Nunca |
| `SCAN_FAILED` | ClamAV no puede analizarlo (cifrado, límites superados, error sobre el fichero), o se agotan los reintentos | Nunca |

- **Nada se da por bueno sin un `OK` explícito** de `clamd`. Un tiempo agotado, una conexión rechazada o una respuesta que no se entiende dejan el documento en `PENDING_SCAN`.
- **Cuándo se analiza**: justo después de confirmar la subida (`@ApplicationModuleListener`), y una tarea programada (ShedLock, ADR 0013) reintenta cada minuto los pendientes cuyo `next_scan_at` ya ha llegado, clínica a clínica (`ClinicBatch`). Entre intentos la espera crece (1, 2, 4… minutos, como máximo 1 hora). A las 24 horas de la subida, un documento aún pendiente pasa a `SCAN_FAILED`.
- **El contenido se lee del almacenamiento** (`DocumentStorage.open`) y se envía a `clamd` con `INSTREAM` por TCP. El cliente es propio (unas 100 líneas): el protocolo es pequeño y así no se añade otra dependencia.
- **Firmas de ClamAV que no son un virus**: con `AlertEncrypted` y `AlertExceedsMax`, `clamd` avisa de un fichero cifrado o demasiado grande para analizarlo entero (`Heuristics.Encrypted.*`, `Heuristics.Limits.Exceeded.*`). Esos casos son `SCAN_FAILED`, no `INFECTED`: no se ha encontrado nada, pero tampoco se ha podido comprobar.
- **Cuarentena**: un documento `INFECTED` se queda en el almacenamiento (ADR 0032: nada se borra) y nunca se sirve ni aparece en la lista de documentos del paciente. El cambio de estado queda en la auditoría (`@AuditedEntity`), y el log registra el identificador del documento y el nombre de la firma, nunca el nombre del fichero. `ADMIN_CLINICA` ve los documentos `INFECTED` y `SCAN_FAILED` de su clínica en `GET /api/v1/clinic/documents/quarantine`: categoría, tamaño, firma, quién lo subió y cuándo, sin contenido y sin el nombre original de los documentos clínicos.

### Quién ve qué

| Tipo | Categorías | Ver | Subir y dar de baja |
| --- | --- | --- | --- |
| Clínicos | `RADIOGRAPH`, `PHOTO`, `REPORT`, `OTHER` | `ODONTOLOGO`, `HIGIENISTA` | `ODONTOLOGO`, `HIGIENISTA` |
| Administrativos | `CONSENT`, `QUOTE` | Todos los roles de clínica | Todos menos `FACTURACION` |

- Los clínicos usan la misma regla que los antecedentes y alergias (M04-T03). `OTHER` es clínico por prudencia: no se sabe qué lleva.
- Las facturas no son una categoría: tendrán su propio módulo.
- La lista de documentos de un paciente solo devuelve las categorías que el usuario puede ver, y solo documentos sin dar de baja que no estén en cuarentena (`PENDING_SCAN` aparece como «en análisis», sin contenido).

### Datos

- Tabla `document` (V025) con `tenant_id`, índice que empieza por él, `enable_tenant_isolation`, `@AuditedEntity(DOCUMENT)` y `@Version`. Las listas cerradas (categoría, estado, motivo de baja) son `CHECK`.
- **El último segmento de la clave es `content_id`, no el id del documento**: `{tenant_id}/patients/{patient_id}/{content_id}`. El contenido se guarda antes que la fila, y Hibernate genera el id de la entidad al guardarla, así que `content_id` (UUID v7) se genera antes de la subida y se guarda en la fila. Sigue siendo solo de identificadores (ADR 0032).
- **Lo subido nunca cambia**: la base de datos solo deja a la aplicación actualizar las columnas del análisis y de la baja (`GRANT UPDATE` por columnas), y un estado final del análisis no se puede abandonar (disparador).
- **El nombre original se guarda cifrado** (`FieldCipher` por `EncryptedStringConverter`, columna `document.original_name`, ADR 0026). Hasta 255 caracteres, sin separadores de ruta ni caracteres de control. Nunca va a la clave del almacenamiento ni a un log o mensaje de error.
- **Baja lógica con motivo de una lista cerrada**: `ENTERED_IN_ERROR`, `WRONG_PATIENT`, `DUPLICATE` e `INFECTED`, con `deleted_at` y `deleted_by`. El contenido se queda en el almacenamiento.
- **Objetos huérfanos**: si la fila no se puede guardar después de guardar el contenido, una transacción aparte (`REQUIRES_NEW`) anota la clave en `storage_orphan`, también con Row Level Security. Si eso también falla, la clave (solo identificadores) queda en el log. El borrado físico (M04-T08) parte de esa tabla.

### ClamAV en el entorno de pruebas

ClamAV usa unos 1,2 GiB solo para tener las firmas cargadas, y por defecto el doble durante la recarga diaria, porque construye el motor nuevo antes de soltar el viejo ([documentación de ClamAV](https://docs.clamav.net/manual/Installing/Docker.html#memory-ram-requirements)).

- **Dos contenedores de la misma imagen**:
  - `clamd` (servicio `clamav`): solo analiza. Arranca `clamd` directamente, sin el script de entrada de la imagen (que cambia el dueño de la base y la descarga si falta, y ninguna de las dos cosas puede hacerse en un volumen de solo lectura sin salida), con `ConcurrentDatabaseReload no` (no duplica la memoria; durante la recarga, de menos de un minuto, no analiza, y el reintento lo cubre) y límite de 2 GB. Lee las firmas de un volumen de solo lectura y las recarga cuando cambian (`SelfCheck`). Está solo en la red interna `scan`, que comparte únicamente con `app`: ni puerto publicado ni salida del servidor. Medido con las firmas completas: unos 950 MiB.
  - `freshclam`: solo actualiza las firmas, cada 2 horas, y comprueba cada base descargada antes de darla por buena (`TestDatabases yes`), con límite de 1,5 GB. Es el único con salida a internet, por una red propia en la que no hay nada más, y no publica nada.
- El presupuesto de memoria del entorno pasa de unos 3,2 GB a unos 6,7 GB en el peor momento. El servidor tiene unos 16 GB.
- Los dos corren con el sistema de ficheros de solo lectura y sin capacidades: `clamav` solo conserva las de pasar al usuario `clamav`, y `freshclam` ya corre como ese usuario, dueño del volumen, sin el punto de entrada de la imagen. Su configuración está en `infra/staging/clamav/`.
- **Espacio temporal de `clamd`**: guarda en `/tmp` cada documento que recibe y lo que desempaqueta de él, hasta 125 MiB por análisis (`StreamMaxLength` y `MaxScanSize`). Es un `tmpfs` de 512 MiB, que cuenta en el límite de 2 GB, con cuatro análisis a la vez como máximo (`MaxThreads 4`); los demás esperan en la cola. Medido: cuatro PDF de 20 MiB cuyo contenido se desempaqueta en 72 MB, a la vez, ocupan 166 MiB como mucho. El peor caso que permite la configuración, cuatro análisis de 125 MiB, llena los 512 MiB. Con las firmas cargadas, unos 950 MiB medidos aquí (la documentación de ClamAV habla de 1,2 GiB), quedan entre unos 300 y 590 MiB de los 2 GB (2048 MiB) para lo demás. Si la memoria del contenedor llegara al límite, el sistema mataría `clamd` y Docker lo reiniciaría, y los documentos de ese momento se reintentarían.
  - **Con poco espacio, `clamd` no avisa**: con 128 MiB, esos cuatro PDF dieron `OK` aunque su registro dice `No space left on device`. Deja sin desempaquetar lo que no cabe y lo da por limpio. Por eso `probar.sh` analiza esos cuatro PDF con los límites del entorno y falla si el registro de `clamd` tiene un error de escritura.
- **La primera descarga de las firmas va aparte**: unos 200 MB de los servidores de ClamAV, que pueden ir lentos o pedir que se espere. `desplegar.sh` la hace antes de arrancar nada, con su propio límite de 60 minutos, y `desplegar.sh --firmas-antivirus` la adelanta sin tocar nada más. Si falla, no arranca nada nuevo. Así el arranque no depende de cuánto tarde, y las siguientes actualizaciones las hace `freshclam` sin parar nada.
- En local sigue el contenedor único del perfil `antivirus`, con la configuración de la imagen: analiza y actualiza.

### El nombre original no llega a ningún registro

- El backend no escribe cabeceras en el log (`LoggedExceptionsTests`, `SqlLoggingConfigurationTests`).
- Caddy no escribe registros de acceso en el entorno de pruebas, pero sus registros de errores incluyen la petición con sus cabeceras. Comprobado con la imagen del entorno: con el backend caído, el registro de errores incluía `X-File-Name`. El `Caddyfile` la quita de todos sus registros (`log default` con `format filter`), y `probar.sh` lo comprueba con una petición real al proxy.

## Consecuencias

- La subida desde el frontend (M05-T05) envía el fichero como cuerpo (`HttpClient.post(url, file)`) y el nombre codificado en `X-File-Name`.
- Un documento recién subido tarda unos segundos en poder verse, y más si ClamAV está recargando o caído. Nunca se sirve antes.
- Un PDF protegido con contraseña queda en `SCAN_FAILED`: hay que subirlo sin contraseña.
- Los tests usan un `clamd` real (Testcontainers) con una base de firmas mínima que solo reconoce EICAR, para que arranque en segundos. La cadena EICAR se construye al ejecutar el test: escrita en el código fuente, el antivirus del equipo de desarrollo pondría el fichero en cuarentena.
- La descarga (M05-T03) solo firma URL de documentos `CLEAN`.

## Alternativas descartadas

- **`multipart/form-data`**: deja el fichero en un temporal del disco sin cifrar.
- **Decidir el tipo por la extensión o por `Content-Type`**: los dos los elige quien sube el fichero.
- **Analizar antes de guardar**: obliga a tener el fichero entero en memoria o en disco mientras ClamAV responde, y una caída de ClamAV haría fallar las subidas. Con el estado `PENDING_SCAN` nada se sirve hasta estar limpio.
- **Un solo contenedor de ClamAV con `freshclam`**: el que analiza tendría salida a internet, y con la recarga concurrente necesita unos 3 GB.
- **Una librería cliente de `clamd`**: el protocolo `INSTREAM` cabe en unas pocas líneas y se prueba contra un `clamd` real.
- **DICOM en esta tarea**: su cabecera lleva datos del paciente y necesita un visor propio (M05-T07).
