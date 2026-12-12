# 0035 — Generación de PDF

Fecha: 2026-12-12 · Estado: aceptada

## Contexto

Presupuestos (M11) y consentimientos (M12) necesitan PDF con los datos del paciente y la identidad de la clínica (M05-T04). Un PDF se guarda años, se envía al paciente y se firma, así que tiene que verse igual en cualquier lector y no puede filtrar datos.

El motor HTML a PDF es la parte delicada:

- carga recursos (CSS, imágenes, fuentes) desde URI que escribe la plantilla;
- interpreta el HTML que sale de los datos;
- y un documento enorme puede ocupar la CPU y la memoria del servidor.

## Decisión

### Bibliotecas

- **Thymeleaf** (Apache 2.0) solo, con la versión de Spring Boot (3.1.7), **sin el starter**: Spring no lo registra para las vistas web. Trae `ognl` 3.4.17, `attoparser` y `unbescape`.
  - Los dos avisos conocidos de `ognl` están corregidos antes de esa versión: CVE-2016-3093 en la 3.0.12 y CVE-2026-113730 en la 3.4.13.
  - Además, ninguna expresión sale de los datos (ver «Plantillas»).
- **OpenHTMLtoPDF** `io.github.openhtmltopdf` 1.2.5, el fork mantenido sobre PDFBox 3.0.8 (LGPL 2.1 o posterior), y no `com.openhtmltopdf`, abandonado sobre PDFBox 2. Se usa como biblioteca sin modificar, que es lo que la LGPL permite sin abrir el resto del código.
- **jsoup** 1.24.1 (MIT) parsea el HTML a DOM con `W3CDom`. Siempre, no solo si hace falta:
  - acepta cualquier HTML, no solo XHTML, que Thymeleaf en modo HTML no garantiza;
  - no lee DTD ni entidades externas, así que no hay XXE.
- En la fecha de este ADR, OSV no tiene avisos abiertos para ninguna de estas versiones ni para sus dependencias (PDFBox, fontbox, xmpbox, graphics2d, javassist).

### Plantillas

- Solo desde el classpath, `templates/pdf/`, en modo HTML, con un único resolvedor (`PdfTemplates`). El nombre de una plantilla, también el de un fragmento, son palabras en minúscula con guiones, opcionalmente en carpetas: nunca `..`.
- Ninguna plantilla se construye desde texto: no hay `StringTemplateResolver` ni de URL o fichero, y solo `PdfTemplates` crea un motor. `PdfTemplateRulesTests` lo verifica.
- Los valores solo con `th:text` o `[[…]]`, que escapan. Están prohibidos en `templates/pdf/` `th:utext`, `[(…)]` y el preprocesado `__…__`, que evaluaría un valor como expresión. Lo verifica el mismo test.
- Los textos salen de `pdf/messages.properties`. Una clave que falta hace fallar la generación en lugar de imprimir `??clave??`.

### Recursos: solo los de la carpeta

- Una plantilla solo llega a ficheros de `templates/pdf/` (CSS e imágenes) y al logo de la petición, con el esquema propio `dentasoft-pdf:`. Tres cerrojos en `PdfResources`:
  - el resolvedor de URI rechaza cualquier otro esquema (`http`, `https`, `file`, `data`, `jar`, `classpath`…), las rutas absolutas y las relativas que salen de la carpeta;
  - los controles de acceso de OpenHTMLtoPDF, antes y después de resolver;
  - los protocolos `http`, `https`, `file`, `ftp`, `jar`, `data` y `classpath` apuntan a una fábrica que no abre nada.
- Vale para `<link>`, `<img>`, `<object>` y para el CSS: `url()`, `@import` y `@font-face`. `PdfGeneratorTests` lo demuestra con un servidor HTTP local, que no recibe ninguna petición, ficheros temporales, `file:/etc/passwd` y `../`. Si se abren las tres barreras, el mismo test falla.
- **Logo**: llega como bytes en `PdfRequest` y la plantilla lo pide como `<img th:if="${clinicLogo}" src="clinic-logo">`. Nunca es una URL ni se lee del classpath. Sin logo, la plantilla funciona igual. Validar sus dimensiones es de M05-T06.

### Formato y metadatos

- **PDF/A-2u**:
  - fuentes Noto Sans regular y negrita (OFL 1.1) incrustadas, que cubren el español y el €;
  - perfil sRGB v4 de Compact ICC Profiles (CC0) como intención de salida;
  - sin las 14 fuentes estándar, que no se incrustan.
  - Noto Sans es también la fuente de reserva: un texto de una familia desconocida se dibuja con ella en lugar de desaparecer.
  - Procedencia, licencias y huellas en `src/main/resources/pdf/README.md`.
- **Metadatos**: el título es un texto fijo de los mensajes (`PdfMetadata.titleKey`), el autor es la clínica, el productor «Dentasoft» y la fecha la de generación.
  - El generador quita cualquier `<title>`, `<meta>`, `<base>` y `<script>` de la plantilla y pone los suyos, así que ningún valor del modelo llega a los metadatos aunque la plantilla lo intente.
- El log de OpenHTMLtoPDF va sin mensajes (`RedactedRendererLogger`): citan el texto que se maqueta y las URI. Solo se registra el identificador de cada aviso.

### Límites (`dentasoft.pdf`)

- Cada documento se genera en un pool propio (`threads`, 2 por defecto) con cola acotada (`queue-capacity`, 16). Con la cola llena falla al momento como `BUSY`.
- Quien lo pide espera como mucho `timeout` (30 s), contando la cola:
  - si el documento no llegó a empezar, falla como `BUSY`, que se puede reintentar;
  - si empezó, falla como `TIMEOUT` y se interrumpe.
- Un fallo de la plantilla o del motor (`FAILED`) se registra con el nombre de la plantilla y las clases de la excepción, sin sus mensajes.
- Hay límites para el HTML (`max-html-size`, 2 MB en bytes UTF-8, antes de maquetar), las páginas (`max-pages`, 50, antes de escribir) y el fichero (`max-output-size`, 10 MB, mientras se escribe). Si se pasan, falla como `TOO_LARGE`.
- La espera es en el hilo de la petición: ningún endpoint responde de forma asíncrona. El render no lee la base de datos ni la clínica activa, así que nada de la petición pasa a otro hilo.

## Consecuencias

- Una plantilla no puede hacer peticiones de red (SSRF) ni leer ficheros del servidor, aunque alguien escriba en ella una URL. Un dato del paciente no puede volverse HTML ni expresión.
- Los PDF son autocontenidos y legibles a largo plazo. El precio son unos 860 KB de fuentes en el jar y PDF de unas decenas de KB por las fuentes incrustadas (en subconjunto).
- OpenHTMLtoPDF no se puede cancelar. Un documento interrumpido por tiempo puede seguir ocupando su hilo hasta que termine la fase en curso, y solo para entre fases. El tamaño del pool acota cuántos pueden quedarse así, y la cola acotada impide que se acumulen peticiones.
- Las plantillas nuevas solo pueden usar Noto Sans y recursos de su carpeta. Otra fuente necesita una licencia libre que permita incrustarla y entrar en `pdf/README.md`.
- La conformidad PDF/A se comprueba en los tests por estructura (XMP `pdfaid`, intención de salida, fuentes incrustadas). La validación completa con veraPDF se hace a mano al cambiar el motor o las fuentes, sin añadirlo como dependencia.

## Alternativas descartadas

- `com.openhtmltopdf`: abandonado, sobre PDFBox 2.
- Flying Saucer con iText: iText 5+ es AGPL o de pago.
- Chrome sin interfaz (Puppeteer, Gotenberg): un servicio más que desplegar y aislar, y un navegador completo con acceso a red.
- JasperReports: plantillas en un formato propio y más pesado para textos largos como los consentimientos.
- El parser XML de OpenHTMLtoPDF: exige XHTML estricto y hay que configurarlo a mano contra XXE.
