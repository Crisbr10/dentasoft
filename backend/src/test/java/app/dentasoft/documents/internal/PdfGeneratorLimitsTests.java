package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.dentasoft.documents.PdfGenerationException;
import app.dentasoft.documents.PdfGenerationException.Reason;
import app.dentasoft.documents.PdfMetadata;
import app.dentasoft.documents.PdfRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

/** A template or data too large never block the server: time, HTML, pages, file and queue (M05-T04, ADR 0035). */
class PdfGeneratorLimitsTests {

    private static final PdfMetadata METADATA = new PdfMetadata("example.title", "Clínica Dental Ejemplo");

    private final List<OpenHtmlToPdfGenerator> generators = new ArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void stopGenerators() {
        release.countDown();
        generators.forEach(OpenHtmlToPdfGenerator::destroy);
    }

    @Test
    void aDocumentWithinTheLimitsIsGenerated() {
        byte[] pdf = generator(limits(Duration.ofSeconds(30), DataSize.ofMegabytes(2), 50, DataSize.ofMegabytes(10)))
                .generate(rows(100));

        assertThat(new String(pdf, 0, 5)).isEqualTo("%PDF-");
    }

    @Test
    void tooMuchHtmlStopsBeforeTheLayout() {
        OpenHtmlToPdfGenerator generator =
                generator(limits(Duration.ofSeconds(30), DataSize.ofKilobytes(4), 50, DataSize.ofMegabytes(10)));

        assertReason(() -> generator.generate(rows(1000)), Reason.TOO_LARGE);
    }

    @Test
    void tooManyPagesStopBeforeWritingThePdf() {
        OpenHtmlToPdfGenerator generator =
                generator(limits(Duration.ofSeconds(30), DataSize.ofMegabytes(2), 2, DataSize.ofMegabytes(10)));

        assertReason(() -> generator.generate(rows(1000)), Reason.TOO_LARGE);
    }

    @Test
    void aTooLargeFileStopsWhileItIsWritten() {
        OpenHtmlToPdfGenerator generator =
                generator(limits(Duration.ofSeconds(30), DataSize.ofMegabytes(2), 50, DataSize.ofKilobytes(8)));

        assertReason(() -> generator.generate(rows(100)), Reason.TOO_LARGE);
    }

    @Test
    void theCallerWaitsNoLongerThanTheTimeout() {
        OpenHtmlToPdfGenerator generator = generator(
                new PdfProperties(Duration.ofMillis(300), DataSize.ofMegabytes(2), 50, DataSize.ofMegabytes(10), 1, 4));
        occupyTheOnlyRenderer(generator);

        long start = System.nanoTime();
        assertReason(() -> generator.generate(rows(1)), Reason.TIMEOUT);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void whenEveryRendererIsBusyAndTheQueueFullItFailsAtOnce() {
        OpenHtmlToPdfGenerator generator = generator(
                new PdfProperties(Duration.ofSeconds(30), DataSize.ofMegabytes(2), 50, DataSize.ofMegabytes(10), 1, 1));
        occupyTheOnlyRenderer(generator);
        generator.executor().submit(() -> {});

        assertReason(() -> generator.generate(rows(1)), Reason.BUSY);
    }

    @Test
    void theLimitsMustBePositive() {
        assertThatThrownBy(() ->
                        new PdfProperties(Duration.ZERO, DataSize.ofMegabytes(2), 50, DataSize.ofMegabytes(10), 2, 16))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PdfProperties(
                        Duration.ofSeconds(1), DataSize.ofMegabytes(2), 0, DataSize.ofMegabytes(10), 2, 16))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PdfProperties(
                        Duration.ofSeconds(1), DataSize.ofMegabytes(2), 50, DataSize.ofBytes(0), 2, 16))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PdfProperties(
                        Duration.ofSeconds(1), DataSize.ofMegabytes(2), 50, DataSize.ofMegabytes(10), 0, 16))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void occupyTheOnlyRenderer(OpenHtmlToPdfGenerator generator) {
        CountDownLatch started = new CountDownLatch(1);
        generator.executor().submit(() -> {
            started.countDown();
            release.await();
            return null;
        });
        try {
            started.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void assertReason(Runnable generation, Reason reason) {
        assertThatThrownBy(generation::run)
                .isInstanceOf(PdfGenerationException.class)
                .extracting(e -> ((PdfGenerationException) e).reason())
                .isEqualTo(reason);
    }

    private OpenHtmlToPdfGenerator generator(PdfProperties properties) {
        ClassLoader classLoader = getClass().getClassLoader();
        OpenHtmlToPdfGenerator generator =
                new OpenHtmlToPdfGenerator(properties, new PdfTemplates(classLoader), classLoader);
        generators.add(generator);
        return generator;
    }

    private static PdfProperties limits(Duration timeout, DataSize maxHtml, int maxPages, DataSize maxOutput) {
        return new PdfProperties(timeout, maxHtml, maxPages, maxOutput, 2, 16);
    }

    private static PdfRequest rows(int count) {
        List<String> rows = IntStream.range(0, count).mapToObj(i -> "Fila " + i).toList();
        return new PdfRequest("test/rows", Locale.forLanguageTag("es-ES"), Map.of("rows", rows), METADATA);
    }
}
