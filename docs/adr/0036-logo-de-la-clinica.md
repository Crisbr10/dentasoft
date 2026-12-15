# 0036 — Logo de la clínica

Fecha: 2026-12-15 · Estado: aceptada

## Contexto

Los documentos que genera la clínica (presupuestos, consentimientos) llevan su logo (M05-T06). Lo sube `ADMIN_CLINICA` y lo ve cualquier miembro. Es un fichero subido por un usuario, así que pasa por los controles de los documentos ([ADR 0033](0033-subida-segura-de-documentos.md)), con dos riesgos propios:

- una imagen se decodifica entera para el PDF ([ADR 0035](0035-generacion-de-pdf.md)): unos pocos KB con dimensiones enormes agotan la memoria;
- una imagen lleva metadatos (EXIF con la ubicación GPS) y puede esconder contenido que no es la imagen.

No es un dato personal ni clínico: se puede borrar de verdad.

## Decisión

### Solo PNG y JPEG, con dimensiones leídas de la cabecera

- El tipo sale del contenido con Apache Tika, filtrado a `image/png` e `image/jpeg`: nunca SVG, que puede llevar scripts, ni GIF ni otros (415).
- 2 MB como máximo (`DENTASOFT_DOCUMENTS_LOGO_MAX_SIZE`) y 2000 × 2000 píxeles (`…_MAX_WIDTH`, `…_MAX_HEIGHT`).
- El ancho y el alto se leen de la cabecera con el `ImageReader` del JDK, sin decodificar la imagen. Una «bomba» (pocos bytes, dimensiones enormes) se rechaza con 422 antes de guardar nada. Una cabecera ilegible también es 422, con el mensaje «Guárdala como PNG o JPEG en RGB».
- Solo hay un logo en análisis a la vez por clínica (409; índice único parcial).

### Primero el antivirus, después la limpieza

1. El fichero se guarda tal como llega en `{clínica}/logo-uploads/{id}`, pendiente (`PENDING_SCAN`).
2. ClamAV analiza ese original. Va primero para que vea lo que de verdad se envió, y para que el decodificador de imágenes nunca reciba nada sin analizar. Solo un `OK` explícito sigue adelante: infectado es `INFECTED` y sin veredicto se reintenta con esperas crecientes (como los documentos, ShedLock) hasta `SCAN_FAILED`.
3. Se decodifica y se vuelve a codificar como PNG sin metadatos, redibujando en ARGB para conservar la transparencia. Así se eliminan EXIF, perfiles y bloques añadidos. Si el JDK no puede decodificarla (por ejemplo, un JPEG aritmético), es `INVALID_IMAGE`.
4. La copia limpia se guarda en `{clínica}/logo/{id}`. Solo se sirve y solo se usa esa copia.

El original se borra en cuanto el logo tiene un estado final.

### Sustitución sin hueco

El logo en uso se sigue mostrando mientras el nuevo se analiza. Al terminar limpio, con los logos de la clínica bloqueados (`SELECT … FOR UPDATE`) y en una transacción:

- se borran las filas anteriores;
- y el nuevo pasa a `CLEAN`.

Un índice único parcial impide dos `CLEAN`. Los objetos del logo anterior se borran después del commit. Un objeto que no se puede borrar queda en `storage_orphan` (`LOGO_NOT_DELETED`).

Un intento rechazado se muestra hasta la siguiente subida, que lo sustituye y borra lo que quedara de él.

### Quitar es borrar

Quitar el logo borra sus filas y sus dos objetos (el original y la copia limpia). No es un dato clínico, así que el borrado es físico, como no lo es en los documentos. La auditoría lo registra (`DELETE`). Un análisis que termina después ve que el logo ya no existe y borra lo que haya guardado.

`DocumentStorage` no gana un método de borrado. Lo hace `LogoObjects`, interno del módulo, que rechaza cualquier clave que no sea `{clínica}/logo/…` o `{clínica}/logo-uploads/…` de la clínica activa: una clave de paciente nunca se puede borrar por ahí (`S3LogoObjectsTests`).

### Ver el logo y usarlo en el PDF

- Cualquier miembro pide una URL firmada a la copia limpia: `POST /api/v1/clinic/logo/download-url`, en línea, `image/png`, nombre `logo.png`. Devuelve 404 si no hay logo limpio.
- **No se audita**: no es un dato personal y se pide en muchas pantallas. Sí se auditan subir, sustituir y quitar (`@AuditedEntity(CLINIC_LOGO)`). Lleva el mismo límite de peticiones por usuario que las descargas de documentos (`DENTASOFT_DOCUMENTS_DOWNLOAD_URLS_PER_MINUTE`, 429).
- `ClinicLogos.cleanLogo()` da los bytes para `PdfRequest.logo` solo si el logo en uso está limpio y coinciden su tamaño y su SHA-256 con los registrados. Si no, el PDF sale sin logo.

### Relé del entorno de pruebas

La lista cerrada de `infra/staging/Caddyfile.almacenamiento` ([ADR 0034](0034-descarga-de-documentos-desde-el-navegador.md)) admite una segunda forma exacta: `/{bucket}/{uuid}/logo/{uuid}` con `inline; filename="logo.png"` e `image/png`. Nunca `logo-uploads`, otro tipo, otro nombre ni otro segmento. Lo prueban `probar.sh` y `StorageRelayTests`, con el relé real.

### Tests

La firma de EICAR para encontrarlo dentro de un PNG (`.ndb`) vive solo en el contenedor de ClamAV de los tests (`TestClamavContainer`), nunca en una imagen ni en la configuración de un entorno.

## Consecuencias

- El tamaño de la copia limpia puede superar el del original (un JPEG pasado a PNG): se lee por su tamaño registrado.
- Cambiar los límites de dimensiones exige pensar en la memoria del PDF. La pantalla los cita (2 MB, 2000 × 2000) y debe cambiar con ellos.
- Deshacer la migración V026 a mano está documentado en su cabecera.
