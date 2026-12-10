package es.crisbr.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import es.crisbr.dentasoft.documents.DocumentMediaType;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The type comes from the content, never from a name or a declared type (M05-T02, ADR 0033). */
class DocumentTypeDetectorTests {

    static final byte[] JPEG = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01, 0x01);
    static final byte[] PNG = bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H', 'D', 'R');
    static final byte[] PDF =
            "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
    /** The start of a Windows executable: what a {@code .exe} renamed as {@code .pdf} holds. */
    static final byte[] EXE = padded(bytes('M', 'Z', 0x90, 0x00, 0x03, 0x00, 0x00, 0x00, 0x04), 512);

    @Test
    void acceptsJpegPngAndPdfByTheirContent() throws IOException {
        assertThat(detect(JPEG)).contains(DocumentMediaType.JPEG);
        assertThat(detect(PNG)).contains(DocumentMediaType.PNG);
        assertThat(detect(PDF)).contains(DocumentMediaType.PDF);
    }

    /** Whatever its name says, an executable is an executable. */
    @Test
    void rejectsAnExecutableRenamedAsAPdf() throws IOException {
        assertThat(detect(EXE)).isEmpty();
    }

    /** SVG is XML and can hold code. */
    @Test
    void rejectsSvg() throws IOException {
        assertThat(detect(("<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\">"
                                + "<script>alert(1)</script></svg>")
                        .getBytes(StandardCharsets.UTF_8)))
                .isEmpty();
        assertThat(detect("<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".getBytes(StandardCharsets.UTF_8)))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "plain text that says it is a jpg",
                "<html><body>radiografia</body></html>",
                "PK\u0003\u0004 a zip",
                "GIF89a"
            })
    void rejectsAnyOtherType(String content) throws IOException {
        assertThat(detect(content.getBytes(StandardCharsets.ISO_8859_1))).isEmpty();
    }

    @Test
    void rejectsEmptyContent() throws IOException {
        assertThat(detect(new byte[0])).isEmpty();
    }

    /** Only the first bytes are read: the whole content can be stored afterwards from the start. */
    @Test
    void leavesTheContentWhereItWas() throws IOException {
        byte[] content = padded(PDF, 200_000);
        InputStream stream = new BufferedInputStream(new ByteArrayInputStream(content), 64 * 1024);

        DocumentTypeDetector.detect(stream);

        assertThat(stream.readAllBytes()).isEqualTo(content);
    }

    @Test
    void needsAStreamThatCanBeReset() {
        InputStream unmarkable = new InputStream() {
            @Override
            public int read() {
                return -1;
            }
        };
        assertThatIllegalArgumentException().isThrownBy(() -> DocumentTypeDetector.detect(unmarkable));
    }

    private static Optional<DocumentMediaType> detect(byte[] content) throws IOException {
        return DocumentTypeDetector.detect(new BufferedInputStream(new ByteArrayInputStream(content)));
    }

    static byte[] bytes(int... values) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int value : values) {
            out.write(value);
        }
        return out.toByteArray();
    }

    static byte[] padded(byte[] start, int length) {
        return Arrays.copyOf(start, Math.max(length, start.length));
    }
}
