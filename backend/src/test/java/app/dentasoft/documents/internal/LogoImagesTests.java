package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import app.dentasoft.documents.DocumentMediaType;
import app.dentasoft.documents.TestLogos;
import app.dentasoft.documents.internal.InvalidLogoUploadException.Problem;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

/**
 * The logo is a PNG or a JPEG by its content, no larger than allowed as its header says, and what is kept is its
 * pixels encoded again, without metadata nor hidden content (M05-T06, ADR 0036).
 */
class LogoImagesTests {

    private static final int MAX = 2000;

    @Test
    void acceptsAPngAndAJpegWithTheirDimensions() {
        assertThat(LogoImages.inspect(TestLogos.png(300, 120), MAX, MAX))
                .isEqualTo(new LogoImages.Inspected(DocumentMediaType.PNG, 300, 120));
        assertThat(LogoImages.inspect(TestLogos.jpeg(64, 48), MAX, MAX))
                .isEqualTo(new LogoImages.Inspected(DocumentMediaType.JPEG, 64, 48));
    }

    @Test
    void acceptsTheMaximumDimensions() {
        assertThat(LogoImages.inspect(TestLogos.png(MAX, MAX), MAX, MAX).width())
                .isEqualTo(MAX);
    }

    /** An SVG can carry scripts; a PDF, a GIF or text named {@code logo.png} are not a PNG either. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>",
                "<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"/>",
                "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n%%EOF\n",
                "GIF89a\u0001\u0000\u0001\u0000",
                "just text, named logo.png"
            })
    void refusesWhatIsNotAPngOrAJpegByItsContent(String content) {
        assertRefused(content.getBytes(StandardCharsets.ISO_8859_1), Problem.TYPE, HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void refusesAnImageWiderOrTallerThanAllowed() {
        assertRefused(TestLogos.png(MAX + 1, 1), Problem.DIMENSIONS, HttpStatus.UNPROCESSABLE_CONTENT);
        assertRefused(TestLogos.png(1, MAX + 1), Problem.DIMENSIONS, HttpStatus.UNPROCESSABLE_CONTENT);
        assertRefused(TestLogos.jpeg(MAX + 1, 8), Problem.DIMENSIONS, HttpStatus.UNPROCESSABLE_CONTENT);
    }

    /**
     * A file of a few hundred bytes that declares 100000 × 100000 pixels (40 GB once decoded) is refused from its
     * header alone: nothing is decoded, so it is quick and needs no memory.
     */
    @Test
    void refusesAPngBombFromItsHeaderWithoutDecodingIt() {
        byte[] bomb = TestLogos.pngBomb(100_000, 100_000);
        assertThat(bomb.length).isLessThan(1024);

        assertThat(Duration.ofNanos(timed(() -> assertRefused(bomb, Problem.DIMENSIONS, null))))
                .isLessThan(Duration.ofSeconds(1));
        assertThat(LogoImages.clean(bomb, DocumentMediaType.PNG, MAX, MAX)).isEmpty();
    }

    @Test
    void refusesAJpegBombFromItsHeaderWithoutDecodingIt() {
        byte[] bomb = TestLogos.jpegBomb(65_000, 65_000);

        assertThat(Duration.ofNanos(timed(() -> assertRefused(bomb, Problem.DIMENSIONS, null))))
                .isLessThan(Duration.ofSeconds(1));
        assertThat(LogoImages.clean(bomb, DocumentMediaType.JPEG, MAX, MAX)).isEmpty();
    }

    @Test
    void refusesAnImageWhoseHeaderCannotBeRead() {
        byte[] png = TestLogos.png(10, 10);
        byte[] damaged = java.util.Arrays.copyOf(png, 20);

        assertRefused(damaged, Problem.UNREADABLE, HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    void theCleanCopyIsAPngWithTheSamePixelsAndNothingHidden() throws IOException {
        byte[] original = TestLogos.withHiddenContent(TestLogos.png(20, 10));
        assertThat(TestLogos.holdsHiddenContent(original)).isTrue();

        byte[] clean =
                LogoImages.clean(original, DocumentMediaType.PNG, MAX, MAX).orElseThrow();

        assertThat(TestLogos.holdsHiddenContent(clean)).isFalse();
        assertThat(LogoImages.inspect(clean, MAX, MAX))
                .isEqualTo(new LogoImages.Inspected(DocumentMediaType.PNG, 20, 10));
        BufferedImage before = read(original);
        BufferedImage after = read(clean);
        for (int x = 0; x < 20; x++) {
            assertThat(after.getRGB(x, 5)).as("pixel %d", x).isEqualTo(before.getRGB(x, 5));
        }
    }

    @Test
    void theCleanCopyOfAJpegHasNoExif() {
        byte[] original = TestLogos.withExif(TestLogos.jpeg(16, 16));
        assertThat(LogoImages.inspect(original, MAX, MAX).mediaType()).isEqualTo(DocumentMediaType.JPEG);
        assertThat(TestLogos.holdsHiddenContent(original)).isTrue();

        byte[] clean =
                LogoImages.clean(original, DocumentMediaType.JPEG, MAX, MAX).orElseThrow();

        assertThat(TestLogos.holdsHiddenContent(clean)).isFalse();
        assertThat(new String(clean, StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
        assertThat(LogoImages.inspect(clean, MAX, MAX))
                .isEqualTo(new LogoImages.Inspected(DocumentMediaType.PNG, 16, 16));
    }

    @Test
    void theCleanCopyKeepsTransparency() throws IOException {
        byte[] clean = LogoImages.clean(TestLogos.transparentPng(), DocumentMediaType.PNG, MAX, MAX)
                .orElseThrow();

        BufferedImage image = read(clean);
        assertThat(image.getColorModel().hasAlpha()).isTrue();
        assertThat(image.getRGB(0, 0) >>> 24).isZero();
        assertThat(image.getRGB(1, 0)).isEqualTo(0x8000FF00);
        assertThat(image.getRGB(2, 0)).isEqualTo(0xFFFF0000);
    }

    @Test
    void theCleanCopyKeepsTheTransparentColourOfAPalette() throws IOException {
        byte[] clean = LogoImages.clean(TestLogos.palettePngWithTransparentIndex(), DocumentMediaType.PNG, MAX, MAX)
                .orElseThrow();

        BufferedImage image = read(clean);
        assertThat(image.getRGB(0, 0) >>> 24).isZero();
        assertThat(image.getRGB(1, 1)).isEqualTo(0xFF0000FF);
    }

    /** The JDK decodes a CMYK JPEG: its clean copy is a PNG like any other. */
    @Test
    void aCmykJpegHasACleanCopy() {
        byte[] cmyk = TestLogos.cmykJpeg();

        byte[] clean = LogoImages.clean(cmyk, DocumentMediaType.JPEG, MAX, MAX).orElseThrow();

        assertThat(LogoImages.inspect(clean, MAX, MAX))
                .isEqualTo(new LogoImages.Inspected(DocumentMediaType.PNG, 8, 8));
    }

    /**
     * Its header is fine, but the JDK cannot decode its pixels (arithmetic coding): it has no clean copy, and becomes
     * INVALID_IMAGE.
     */
    @Test
    void aJpegTheJdkCannotDecodeHasNoCleanCopy() {
        byte[] arithmetic = TestLogos.arithmeticJpeg();
        assertThat(LogoImages.inspect(arithmetic, MAX, MAX))
                .isEqualTo(new LogoImages.Inspected(DocumentMediaType.JPEG, 8, 8));

        assertThat(LogoImages.clean(arithmetic, DocumentMediaType.JPEG, MAX, MAX))
                .isEmpty();
    }

    @Test
    void aPngWithDamagedPixelsHasNoCleanCopy() {
        byte[] png = TestLogos.png(50, 50);
        // Keeps the header and cuts the compressed pixels short.
        byte[] damaged = java.util.Arrays.copyOf(png, 60);

        assertThat(LogoImages.clean(damaged, DocumentMediaType.PNG, MAX, MAX)).isEmpty();
    }

    private static void assertRefused(byte[] content, Problem problem, HttpStatus status) {
        assertThatExceptionOfType(InvalidLogoUploadException.class)
                .isThrownBy(() -> LogoImages.inspect(content, MAX, MAX))
                .satisfies(error -> {
                    assertThat(error.problem()).isEqualTo(problem);
                    if (status != null) {
                        assertThat(error.getStatusCode()).isEqualTo(status);
                    }
                });
    }

    private static long timed(Runnable action) {
        long start = System.nanoTime();
        action.run();
        return System.nanoTime() - start;
    }

    private static BufferedImage read(byte[] png) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(png));
    }
}
