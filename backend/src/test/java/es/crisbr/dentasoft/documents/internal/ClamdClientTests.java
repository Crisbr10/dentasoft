package es.crisbr.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import es.crisbr.dentasoft.TestClamavContainer;
import es.crisbr.dentasoft.TestEicar;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The {@code INSTREAM} protocol of {@code clamd}, against a real one and against a fake that misbehaves (ADR 0033). */
class ClamdClientTests {

    private static final byte[] PDF = "%PDF-1.7\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    // Against a real clamd

    @Test
    void aCleanContentIsOk() throws IOException {
        assertThat(real().scan(new ByteArrayInputStream(PDF))).isEqualTo(new ClamdVerdict.Clean());
    }

    @Test
    void eicarIsFound() throws IOException {
        assertThat(real().scan(new ByteArrayInputStream(TestEicar.file())))
                .isInstanceOfSatisfying(
                        ClamdVerdict.Found.class,
                        found -> assertThat(found.signature()).containsIgnoringCase("Eicar"));
    }

    /** ClamAV opens the PDF: an infected stream inside is found. */
    @Test
    void eicarInsideAPdfIsFound() throws IOException {
        assertThat(real().scan(new ByteArrayInputStream(TestEicar.insidePdf())))
                .isInstanceOfSatisfying(
                        ClamdVerdict.Found.class,
                        found -> assertThat(found.signature()).containsIgnoringCase("Eicar"));
    }

    /** Larger than one chunk: the content is sent in several, and the infected part comes after the first. */
    @Test
    void aContentOfSeveralChunksIsScannedWhole() throws IOException {
        byte[] pdf = TestEicar.insidePdf();
        byte[] header = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        byte[] comment = ("%" + "a".repeat(150_000) + "\n").getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream large = new ByteArrayOutputStream();
        large.write(header);
        large.write(comment);
        large.write(pdf, header.length, pdf.length - header.length);

        assertThat(real().scan(new ByteArrayInputStream(large.toByteArray()))).isInstanceOf(ClamdVerdict.Found.class);
    }

    // Against a fake clamd

    @Test
    void sendsTheContentInChunksEndingWithAnEmptyOne() throws Exception {
        try (FakeClamd fake = new FakeClamd("stream: OK")) {
            byte[] content = new byte[150_000];
            Arrays.fill(content, (byte) 7);

            assertThat(fake.client().scan(new ByteArrayInputStream(content))).isEqualTo(new ClamdVerdict.Clean());

            assertThat(fake.command()).isEqualTo("zINSTREAM");
            assertThat(fake.received()).isEqualTo(content);
        }
    }

    @Test
    void readsTheVerdicts() throws Exception {
        assertThat(ClamdClient.verdict("stream: OK")).isEqualTo(new ClamdVerdict.Clean());
        assertThat(ClamdClient.verdict("stream: Win.Test.EICAR_HDB-1 FOUND"))
                .isEqualTo(new ClamdVerdict.Found("Win.Test.EICAR_HDB-1"));
        assertThat(ClamdClient.verdict("INSTREAM size limit exceeded. ERROR")).isEqualTo(new ClamdVerdict.TooLarge());
    }

    /** A signature name with anything strange is never stored as it came. */
    @Test
    void anUnreadableSignatureIsNotKept() throws Exception {
        assertThat(ClamdClient.verdict("stream: Ana García {x} FOUND")).isEqualTo(new ClamdVerdict.Found("UNREADABLE"));
    }

    @Test
    void encryptedOrOversizedContentIsNotChecked() {
        assertThat(new ClamdVerdict.Found("Heuristics.Encrypted.PDF").notChecked())
                .isTrue();
        assertThat(new ClamdVerdict.Found("Heuristics.Limits.Exceeded.MaxFileSize").notChecked())
                .isTrue();
        assertThat(new ClamdVerdict.Found("Eicar-Signature").notChecked()).isFalse();
    }

    /** Only an explicit OK is clean: anything else that is not a verdict is "no answer", and tried again. */
    @ParameterizedTest
    @ValueSource(strings = {"", "OK", "stream: ", "Can't allocate memory ERROR", "stream: OK please", "PONG"})
    void anythingElseIsNoVerdict(String reply) throws Exception {
        try (FakeClamd fake = new FakeClamd(reply)) {
            assertThatExceptionOfType(ClamdUnavailableException.class)
                    .isThrownBy(() -> fake.client().scan(new ByteArrayInputStream(PDF)));
        }
    }

    @Test
    void aClosedConnectionIsNoVerdict() throws Exception {
        try (FakeClamd fake = new FakeClamd(null)) {
            assertThatExceptionOfType(ClamdUnavailableException.class)
                    .isThrownBy(() -> fake.client().scan(new ByteArrayInputStream(PDF)));
        }
    }

    @Test
    void aClamdThatDoesNotAnswerIsNoVerdict() throws Exception {
        try (FakeClamd fake = new FakeClamd(FakeClamd.SILENT)) {
            ClamdClient client = fake.client(Duration.ofMillis(300));

            assertThatExceptionOfType(ClamdUnavailableException.class)
                    .isThrownBy(() -> client.scan(new ByteArrayInputStream(PDF)));
        }
    }

    @Test
    void anUnreachableClamdIsNoVerdict() {
        ClamdClient client = new ClamdClient(properties("127.0.0.1", 1, Duration.ofSeconds(5)));

        assertThatExceptionOfType(ClamdUnavailableException.class)
                .isThrownBy(() -> client.scan(new ByteArrayInputStream(PDF)));
    }

    /** A content that cannot be read is not a problem of clamd: its own error goes on. */
    @Test
    void aContentThatCannotBeReadIsNotTakenForClamd() throws Exception {
        try (FakeClamd fake = new FakeClamd("stream: OK")) {
            InputStream broken = new InputStream() {
                @Override
                public int read() throws IOException {
                    throw new IOException("broken");
                }
            };

            assertThatExceptionOfType(IOException.class)
                    .isThrownBy(() -> fake.client().scan(broken))
                    .isNotInstanceOf(ClamdUnavailableException.class)
                    .withMessage("broken");
        }
    }

    private static ClamdClient real() {
        return new ClamdClient(
                properties(TestClamavContainer.host(), TestClamavContainer.port(), Duration.ofSeconds(30)));
    }

    static ClamavProperties properties(String host, int port, Duration readTimeout) {
        return new ClamavProperties(host, port, Duration.ofSeconds(5), readTimeout, Duration.ofHours(24), 50);
    }

    /** One connection of {@code clamd}: reads the command and the chunks, and answers {@code reply}. */
    private static final class FakeClamd implements AutoCloseable {

        /** Reads everything and never answers. */
        static final String SILENT = "\u0001silent";

        private final ServerSocket server = new ServerSocket(0);
        private final CompletableFuture<String> command = new CompletableFuture<>();
        private final ByteArrayOutputStream received = new ByteArrayOutputStream();
        private final Thread thread;

        FakeClamd(String reply) throws IOException {
            thread = Thread.ofVirtual().start(() -> serve(reply));
        }

        private void serve(String reply) {
            try (Socket socket = server.accept()) {
                DataInputStream in = new DataInputStream(socket.getInputStream());
                ByteArrayOutputStream name = new ByteArrayOutputStream();
                int value;
                while ((value = in.read()) > 0) {
                    name.write(value);
                }
                command.complete(name.toString(StandardCharsets.US_ASCII));
                int length;
                while ((length = in.readInt()) > 0) {
                    received.write(in.readNBytes(length));
                }
                if (SILENT.equals(reply)) {
                    Thread.sleep(5_000);
                    return;
                }
                if (reply != null) {
                    OutputStream out = socket.getOutputStream();
                    out.write((reply + "\0").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                }
            } catch (IOException | InterruptedException e) {
                command.completeExceptionally(e);
            }
        }

        ClamdClient client() {
            return client(Duration.ofSeconds(5));
        }

        ClamdClient client(Duration readTimeout) {
            return new ClamdClient(properties("127.0.0.1", server.getLocalPort(), readTimeout));
        }

        String command() throws Exception {
            return command.get(5, TimeUnit.SECONDS);
        }

        byte[] received() throws InterruptedException {
            thread.join(Duration.ofSeconds(5));
            return received.toByteArray();
        }

        @Override
        public void close() throws IOException {
            thread.interrupt();
            server.close();
        }
    }
}
