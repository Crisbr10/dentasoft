package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.dentasoft.documents.PdfGenerationException;
import app.dentasoft.documents.PdfGenerationException.Reason;
import app.dentasoft.documents.PdfMetadata;
import app.dentasoft.documents.PdfRequest;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.xmpbox.XMPMetadata;
import org.apache.xmpbox.schema.PDFAIdentificationSchema;
import org.apache.xmpbox.xml.DomXmpParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

/** The PDF generation: PDF/A, fonts, metadata, logo, sandbox of resources and limits (M05-T04, ADR 0035). */
class PdfGeneratorTests {

    private static final Locale SPANISH = Locale.forLanguageTag("es-ES");
    private static final PdfMetadata METADATA = new PdfMetadata("example.title", "Clínica Dental Ejemplo");
    private static final String PATIENT = "Zacarías Inventado Pérez";

    private final List<OpenHtmlToPdfGenerator> generators = new ArrayList<>();

    @AfterEach
    void stopGenerators() {
        generators.forEach(OpenHtmlToPdfGenerator::destroy);
    }

    @Test
    void theExampleTemplateIsGeneratedAsPdfA2uWithEmbeddedFonts() throws IOException {
        byte[] pdf = generator(limits()).generate(example(null));

        try (PDDocument document = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(document);
            assertThat(text)
                    .contains("Documento de ejemplo", "áéíóú, ñ, ü", "Clínica Dental Ejemplo", "1.234,56 €", PATIENT);
            assertThat(fonts(document)).isNotEmpty().allSatisfy(font -> {
                assertThat(font.isEmbedded()).as(font.getName()).isTrue();
                assertThat(font.getName()).contains("NotoSans");
            });
            assertThat(document.getDocumentCatalog().getOutputIntents()).hasSize(1);
            XMPMetadata xmp = xmp(document);
            PDFAIdentificationSchema pdfa = xmp.getPDFAIdentificationSchema();
            assertThat(pdfa.getPart()).isEqualTo(2);
            assertThat(pdfa.getConformance()).isEqualTo("U");
        }
    }

    @Test
    void theMetadataAreTheTitleTheClinicAndTheDate() throws Exception {
        Calendar before = Calendar.getInstance();
        before.add(Calendar.SECOND, -1);

        byte[] pdf = generator(limits()).generate(example(null));

        Calendar after = Calendar.getInstance();
        after.add(Calendar.SECOND, 1);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDDocumentInformation info = document.getDocumentInformation();
            assertThat(info.getTitle()).isEqualTo("Documento de ejemplo");
            assertThat(info.getAuthor()).isEqualTo("Clínica Dental Ejemplo");
            assertThat(info.getProducer()).isEqualTo("Dentasoft");
            assertThat(info.getCreationDate()).isBetween(before, after);
            assertThat(xmp(document).getDublinCoreSchema().getTitle()).isEqualTo("Documento de ejemplo");
        }
    }

    @Test
    void noModelValueReachesTheMetadataEvenIfTheTemplateTries() throws IOException {
        PdfRequest request = new PdfRequest("test/metadata-leak", SPANISH, Map.of("patientName", PATIENT), METADATA);

        byte[] pdf = generator(limits()).generate(request);

        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(document)).contains(PATIENT);
            PDDocumentInformation info = document.getDocumentInformation();
            assertThat(info.getTitle()).isEqualTo("Documento de ejemplo");
            assertThat(info.getAuthor()).isEqualTo("Clínica Dental Ejemplo");
            assertThat(info.getSubject()).isNull();
            assertThat(info.getKeywords()).isNull();
            for (String key : info.getMetadataKeys()) {
                assertThat(String.valueOf(info.getCustomMetadataValue(key)))
                        .as(key)
                        .doesNotContain("Zacarías");
            }
            String xmp = new String(document.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
            assertThat(xmp).doesNotContain("Zacarías").doesNotContain("Inventado");
        }
    }

    @Test
    void valuesAreEscapedAsText() throws IOException {
        Map<String, Object> variables = exampleVariables();
        variables.put("patientName", "<b>Ana</b><script>x()</script>");

        byte[] pdf = generator(limits()).generate(new PdfRequest("example", SPANISH, variables, METADATA));

        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(document)).contains("<b>Ana</b><script>x()</script>");
        }
    }

    @Test
    void withoutLogoTheTemplateWorksAndHasNoImage() throws IOException {
        byte[] pdf = generator(limits()).generate(example(null));

        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(images(document)).isEmpty();
        }
    }

    @Test
    void theLogoArrivesAsBytesAndIsDrawn() throws IOException {
        byte[] pdf = generator(limits()).generate(example(png()));

        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(images(document)).hasSize(1);
        }
    }

    @Test
    void aStyleOfTheTemplateFolderIsLoaded() throws IOException {
        byte[] pdf = generator(limits()).generate(new PdfRequest("test/inside", SPANISH, Map.of(), METADATA));

        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(document)).contains("INSIDE-CSS-LOADED");
        }
    }

    @Test
    void noResourceOfTheNetworkTheDiskOrOutsideTheFolderIsLoaded(@TempDir Path directory) throws IOException {
        Path css = Files.writeString(directory.resolve("file.css"), "body::before { content: 'FILE-CSS-LOADED'; }");
        Path image = Files.write(directory.resolve("file.png"), png());
        Path font =
                Files.copy(Path.of("src/main/resources/pdf/fonts/NotoSans-Regular.ttf"), directory.resolve("file.ttf"));
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            byte[] body = "body::before { content: 'HTTP-CSS-LOADED'; }".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String http = "http://" + server.getAddress().getHostString() + ":"
                    + server.getAddress().getPort();
            Map<String, Object> variables = Map.of(
                    "httpCss", http + "/style.css",
                    "httpImport", http + "/import.css",
                    "httpFont", http + "/font.ttf",
                    "httpImage", http + "/image.png",
                    "fileCss", css.toUri().toString(),
                    "fileFont", font.toUri().toString(),
                    "fileImage", image.toUri().toString());

            byte[] pdf = generator(limits()).generate(new PdfRequest("test/external", SPANISH, variables, METADATA));

            assertThat(requests).hasValue(0);
            try (PDDocument document = Loader.loadPDF(pdf)) {
                assertThat(new PDFTextStripper().getText(document))
                        .contains("Http font", "Escaped font")
                        .doesNotContain(
                                "HTTP-CSS-LOADED", "FILE-CSS-LOADED", "OUTSIDE-CSS-LOADED", "DATA-CSS-LOADED", "root:");
                assertThat(images(document)).isEmpty();
                assertThat(fonts(document))
                        .allSatisfy(f -> assertThat(f.getName()).contains("NotoSans"));
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aFragmentOutsideTheFolderIsRefused() {
        PdfRequest request = new PdfRequest("test/fragment-outside", SPANISH, Map.of(), METADATA);

        assertThatThrownBy(() -> generator(limits()).generate(request))
                .isInstanceOf(PdfGenerationException.class)
                .extracting(e -> ((PdfGenerationException) e).reason())
                .isEqualTo(Reason.FAILED);
    }

    @Test
    void aMissingTextFailsInsteadOfPrintingItsKey() {
        PdfRequest request = new PdfRequest("test/missing-message", SPANISH, Map.of(), METADATA);

        assertThatThrownBy(() -> generator(limits()).generate(request))
                .isInstanceOf(PdfGenerationException.class)
                .extracting(e -> ((PdfGenerationException) e).reason())
                .isEqualTo(Reason.FAILED);
    }

    @Test
    void aMissingTemplateFails() {
        PdfRequest request = new PdfRequest("test/missing", SPANISH, Map.of(), METADATA);

        assertThatThrownBy(() -> generator(limits()).generate(request))
                .isInstanceOf(PdfGenerationException.class)
                .extracting(e -> ((PdfGenerationException) e).reason())
                .isEqualTo(Reason.FAILED);
    }

    private OpenHtmlToPdfGenerator generator(PdfProperties properties) {
        ClassLoader classLoader = getClass().getClassLoader();
        OpenHtmlToPdfGenerator generator =
                new OpenHtmlToPdfGenerator(properties, new PdfTemplates(classLoader), classLoader);
        generators.add(generator);
        return generator;
    }

    static PdfProperties limits() {
        return new PdfProperties(Duration.ofSeconds(30), DataSize.ofMegabytes(2), 50, DataSize.ofMegabytes(10), 2, 16);
    }

    private static PdfRequest example(byte[] logo) {
        return new PdfRequest("example", SPANISH, exampleVariables(), METADATA, logo);
    }

    private static Map<String, Object> exampleVariables() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("clinicName", "Clínica Dental Ejemplo");
        variables.put("patientName", PATIENT);
        variables.put("amount", "1.234,56 €");
        return variables;
    }

    private static byte[] png() throws IOException {
        BufferedImage image = new BufferedImage(4, 2, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static XMPMetadata xmp(PDDocument document) throws IOException {
        try {
            return new DomXmpParser()
                    .parse(document.getDocumentCatalog().getMetadata().toByteArray());
        } catch (org.apache.xmpbox.xml.XmpParsingException e) {
            throw new IOException(e);
        }
    }

    private static List<PDFont> fonts(PDDocument document) throws IOException {
        List<PDFont> fonts = new ArrayList<>();
        for (PDPage page : document.getPages()) {
            collect(page.getResources(), fonts, new ArrayList<>());
        }
        return fonts;
    }

    private static List<PDImageXObject> images(PDDocument document) throws IOException {
        List<PDImageXObject> images = new ArrayList<>();
        for (PDPage page : document.getPages()) {
            collect(page.getResources(), new ArrayList<>(), images);
        }
        return images;
    }

    private static void collect(PDResources resources, List<PDFont> fonts, List<PDImageXObject> images)
            throws IOException {
        if (resources == null) {
            return;
        }
        for (COSName name : resources.getFontNames()) {
            fonts.add(resources.getFont(name));
        }
        for (COSName name : resources.getXObjectNames()) {
            var object = resources.getXObject(name);
            if (object instanceof PDImageXObject image) {
                images.add(image);
            } else if (object instanceof PDFormXObject form) {
                collect(form.getResources(), fonts, images);
            }
        }
    }
}
