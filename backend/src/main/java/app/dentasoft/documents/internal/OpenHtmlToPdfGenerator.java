package app.dentasoft.documents.internal;

import app.dentasoft.documents.PdfGenerationException;
import app.dentasoft.documents.PdfGenerationException.Reason;
import app.dentasoft.documents.PdfGenerator;
import app.dentasoft.documents.PdfRequest;
import app.dentasoft.shared.Logging;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FSFontUseCase;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceControlPriority;
import com.openhtmltopdf.pdfboxout.PdfBoxRenderer;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder.PdfAConformance;
import com.openhtmltopdf.util.XRLog;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;

/**
 * {@link PdfGenerator} with Thymeleaf, jsoup and OpenHTMLtoPDF (M05-T04, ADR 0035).
 *
 * <p>The template becomes HTML, jsoup parses it into a DOM (no DTD nor external entities, and any HTML, not only
 * XHTML), and OpenHTMLtoPDF lays it out as PDF/A-2u with Noto Sans embedded and the sRGB output intent. Resources come
 * only from {@link PdfResources}.
 *
 * <p>Each document runs in a thread of its own pool and the caller waits for it at most {@code
 * dentasoft.pdf.timeout}, queue included: one that never got a renderer fails as busy. No endpoint answers asynchronously, and the render reads neither the database nor the active
 * clinic, so nothing of the request crosses threads. The HTML, the pages and the file have limits, checked before the
 * next step; a document past its time is interrupted, and checked for it between steps.
 */
final class OpenHtmlToPdfGenerator implements PdfGenerator, DisposableBean {

    /** The family of the embedded fonts: the templates' CSS names it. */
    static final String FONT_FAMILY = "Noto Sans";

    static final String PRODUCER = "Dentasoft";

    private static final Logger log = LoggerFactory.getLogger(OpenHtmlToPdfGenerator.class);

    private final PdfProperties properties;
    private final PdfTemplates templates;
    private final ClassLoader classLoader;
    private final ThreadPoolExecutor executor;
    private final byte[] regular;
    private final byte[] bold;
    private final byte[] colorProfile;

    OpenHtmlToPdfGenerator(PdfProperties properties, PdfTemplates templates, ClassLoader classLoader) {
        this.properties = properties;
        this.templates = templates;
        this.classLoader = classLoader;
        this.regular = read(classLoader, "pdf/fonts/NotoSans-Regular.ttf");
        this.bold = read(classLoader, "pdf/fonts/NotoSans-Bold.ttf");
        this.colorProfile = read(classLoader, "pdf/color/sRGB-v4.icc");
        XRLog.setLoggerImpl(new RedactedRendererLogger());
        AtomicInteger counter = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(
                properties.threads(),
                properties.threads(),
                0,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(properties.queueCapacity()),
                task -> {
                    Thread thread = new Thread(task, "pdf-renderer-" + counter.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
    }

    @Override
    public byte[] generate(PdfRequest request) {
        AtomicBoolean started = new AtomicBoolean();
        Future<byte[]> rendering;
        try {
            rendering = executor.submit(() -> {
                started.set(true);
                return render(request);
            });
        } catch (RejectedExecutionException e) {
            throw new PdfGenerationException(Reason.BUSY, "Every PDF renderer is busy");
        }
        try {
            return rendering.get(properties.timeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            rendering.cancel(true);
            if (!started.get()) {
                // It never left the queue: the renderers are overloaded, not the template slow, so it may be retried.
                log.warn(
                        "PDF template {} waited longer than {} for a renderer",
                        request.template(),
                        properties.timeout());
                throw new PdfGenerationException(
                        Reason.BUSY, "No PDF renderer was free within " + properties.timeout());
            }
            log.warn("PDF template {} took longer than {}", request.template(), properties.timeout());
            throw new PdfGenerationException(Reason.TIMEOUT, "The PDF took longer than " + properties.timeout());
        } catch (InterruptedException e) {
            rendering.cancel(true);
            Thread.currentThread().interrupt();
            throw new PdfGenerationException(Reason.FAILED, "Interrupted while waiting for the PDF", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof PdfGenerationException failure) {
                throw failure;
            }
            // Only the template and the classes of the failure: its messages may quote the document.
            log.warn("PDF template {} failed", request.template(), Logging.redacted(e.getCause()));
            throw new PdfGenerationException(Reason.FAILED, "The PDF could not be generated", e.getCause());
        }
    }

    private byte[] render(PdfRequest request) throws IOException {
        Map<String, Object> variables = new LinkedHashMap<>(request.variables());
        variables.put(PdfRequest.LOGO_VARIABLE, request.logo() != null);
        String html = templates.render(request.template(), request.locale(), variables);
        if (html.getBytes(StandardCharsets.UTF_8).length
                > properties.maxHtmlSize().toBytes()) {
            throw tooLarge("The HTML of the PDF is larger than " + properties.maxHtmlSize());
        }
        stopIfInterrupted();

        Document parsed = Jsoup.parse(html);
        replaceMetadata(
                parsed,
                templates.message(request.metadata().titleKey(), request.locale()),
                request.metadata().author());
        parsed.selectFirst("html").attr("lang", request.locale().toLanguageTag());
        org.w3c.dom.Document dom = new W3CDom().fromJsoup(parsed);
        stopIfInterrupted();

        PdfResources resources = new PdfResources(classLoader, request.logo());
        LimitedOutputStream out =
                new LimitedOutputStream(properties.maxOutputSize().toBytes());
        PdfRendererBuilder builder = new PdfRendererBuilder()
                .withW3cDocument(dom, PdfResources.BASE_URI)
                .useUriResolver(PdfResources::resolve)
                .useExternalResourceAccessControl(
                        resources::allowedBeforeResolving, ExternalResourceControlPriority.RUN_BEFORE_RESOLVING_URI)
                .useExternalResourceAccessControl(
                        resources::allowedAfterResolving, ExternalResourceControlPriority.RUN_AFTER_RESOLVING_URI)
                .useProtocolsStreamImplementation(resources::open, PdfResources.SCHEME)
                .useProtocolsStreamImplementation(
                        PdfResources::refuse, "http", "https", "file", "ftp", "jar", "data", "classpath")
                .useHttpStreamImplementation(PdfResources::refuse)
                .useStandard14Fonts(false);
        // Noto Sans is the font of the documents and also the fallback of any family the template names: without the
        // standard fonts, which PDF/A forbids because they are not embedded, a text of an unknown family would vanish.
        for (FSFontUseCase use : List.of(FSFontUseCase.DOCUMENT, FSFontUseCase.FALLBACK_PRE)) {
            builder.useFont(
                            () -> new ByteArrayInputStream(regular),
                            FONT_FAMILY,
                            400,
                            FontStyle.NORMAL,
                            true,
                            Set.of(use))
                    .useFont(
                            () -> new ByteArrayInputStream(bold),
                            FONT_FAMILY,
                            700,
                            FontStyle.NORMAL,
                            true,
                            Set.of(use));
        }
        builder.usePdfAConformance(PdfAConformance.PDFA_2_U)
                .useColorProfile(colorProfile)
                .withProducer(PRODUCER)
                .toStream(out);
        try (PdfBoxRenderer renderer = builder.buildPdfRenderer()) {
            renderer.layout();
            int pages = renderer.getRootBox().getLayer().getPages().size();
            if (pages > properties.maxPages()) {
                throw tooLarge("The PDF has more than " + properties.maxPages() + " pages");
            }
            stopIfInterrupted();
            renderer.createPDF();
        } catch (IOException | RuntimeException e) {
            if (out.exceeded()) {
                throw tooLarge("The PDF is larger than " + properties.maxOutputSize());
            }
            throw e;
        }
        if (out.exceeded()) {
            throw tooLarge("The PDF is larger than " + properties.maxOutputSize());
        }
        return out.toByteArray();
    }

    /**
     * The title and author of the file come from the request, never from the template: any {@code <title>}, {@code
     * <meta>} or {@code <base>} of the template is dropped, so no value of the model reaches the metadata, and the
     * base of the URIs stays {@link PdfResources#BASE_URI}.
     */
    private static void replaceMetadata(Document parsed, String title, String author) {
        parsed.select("title, meta, base, script").remove();
        Element head = parsed.head();
        head.appendElement("title").text(title);
        head.appendElement("meta").attr("name", "author").attr("content", author);
    }

    private static void stopIfInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new PdfGenerationException(Reason.TIMEOUT, "The PDF was stopped");
        }
    }

    private PdfGenerationException tooLarge(String message) {
        log.warn("PDF too large: {}", message);
        return new PdfGenerationException(Reason.TOO_LARGE, message);
    }

    private static byte[] read(ClassLoader classLoader, String resource) {
        try (InputStream in = classLoader.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Missing PDF resource " + resource);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The pool of renderers, for the tests that fill it. */
    ThreadPoolExecutor executor() {
        return executor;
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }

    /** Fails once more than {@code limit} bytes are written, before keeping them. */
    static final class LimitedOutputStream extends ByteArrayOutputStream {

        private final long limit;
        private boolean exceeded;

        LimitedOutputStream(long limit) {
            this.limit = limit;
        }

        @Override
        public synchronized void write(int b) {
            ensureRoom(1);
            super.write(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            ensureRoom(len);
            super.write(b, off, len);
        }

        boolean exceeded() {
            return exceeded;
        }

        private void ensureRoom(int length) {
            if ((long) count + length > limit) {
                exceeded = true;
                throw new UncheckedIOException(new IOException("The PDF is larger than " + limit + " bytes"));
            }
        }
    }
}
