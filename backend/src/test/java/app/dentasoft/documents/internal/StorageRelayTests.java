package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.TestSeaweedFsContainer;
import app.dentasoft.documents.DocumentStorage;
import app.dentasoft.documents.DownloadDisposition;
import app.dentasoft.documents.DownloadUrl;
import app.dentasoft.documents.DownloadUrlLifetime;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.TestLogos;
import app.dentasoft.tenancy.TenantContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * The relay of the test environment ({@code infra/staging/Caddyfile.almacenamiento}, M05-T03, ADR 0034) in front of a
 * real SeaweedFS, with the image of the proxy ({@code infra/staging/imagenes.env}): a URL the backend signs passes its
 * filter and downloads, through the relay, the document as it was stored; once expired, it does not. If a new version
 * of the SDK signs other parameters, or in another order, the relay refuses them and this test fails.
 *
 * <p>The URLs are signed for the relay's address, as the backend signs them for {@code DENTASOFT_S3_PUBLIC_ENDPOINT}:
 * SeaweedFS only accepts them if the Host reaches it unchanged through the relay. Which requests the relay refuses is
 * {@code infra/staging/probar.sh}.
 */
class StorageRelayTests {

    private static final String BUCKET = "dentasoft-relay-documents";
    private static final UUID CLINIC = UUID.randomUUID();
    private static final String DOWNLOAD_NAME = "radiografia-2026-12-11.jpg";
    private static final Path INFRA = Path.of("..", "infra", "staging");

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    /** The port storage-relay listens on, as in compose.staging.yml. */
    private static final int RELAY_PORT = 8080;
    /** Every S3 client and signer a test builds, closed at the end. */
    private static final List<AutoCloseable> CLIENTS = new ArrayList<>();

    private static Network network;
    private static GenericContainer<?> seaweedfs;
    private static GenericContainer<?> relay;
    private static String backendEndpoint;
    private static String publicEndpoint;
    private static S3Client s3;
    private static DocumentStorage storage;

    @BeforeAll
    static void start() {
        network = Network.newNetwork();
        seaweedfs = TestSeaweedFsContainer.newContainer().withNetwork(network).withNetworkAliases("seaweedfs");
        seaweedfs.start();
        relay = new GenericContainer<>(caddyImage())
                .withNetwork(network)
                .withEnv("DENTASOFT_S3_BUCKET", BUCKET)
                .withCopyFileToContainer(
                        MountableFile.forHostPath(INFRA.resolve("Caddyfile.almacenamiento")), "/etc/caddy/Caddyfile")
                .withExposedPorts(RELAY_PORT)
                // Its health endpoint listens on its loopback only: the 404 of an unknown path says it is up.
                .waitingFor(Wait.forHttp("/").forPort(RELAY_PORT).forStatusCode(404));
        relay.start();

        backendEndpoint =
                "http://" + seaweedfs.getHost() + ":" + seaweedfs.getMappedPort(TestSeaweedFsContainer.S3_PORT);
        publicEndpoint = "http://" + relay.getHost() + ":" + relay.getMappedPort(RELAY_PORT);
        S3StorageProperties properties = properties(Duration.ofMinutes(2));
        s3 = S3StorageConfiguration.client(properties);
        CLIENTS.add(s3);
        storage = storage(properties);
        s3.createBucket(create -> create.bucket(BUCKET));
    }

    @AfterAll
    static void stop() throws Exception {
        for (AutoCloseable client : CLIENTS) {
            client.close();
        }
        CLIENTS.clear();
        if (relay != null) {
            relay.stop();
        }
        if (seaweedfs != null) {
            seaweedfs.stop();
        }
        if (network != null) {
            network.close();
        }
    }

    @Test
    void aUrlTheBackendSignsDownloadsTheDocumentThroughTheRelay() throws Exception {
        byte[] content = randomBytes(4096);
        StorageKey key = store(content, "image/jpeg");

        DownloadUrl url =
                asClinic(() -> storage.downloadUrl(key, DOWNLOAD_NAME, "image/jpeg", DownloadDisposition.ATTACHMENT));
        HttpResponse<byte[]> response = get(url.uri());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(content);
        assertThat(response.headers().firstValue("Content-Disposition"))
                .contains("attachment; filename=\"" + DOWNLOAD_NAME + "\"");
        assertThat(response.headers().firstValue("Content-Type")).contains("image/jpeg");
        assertThat(response.headers().firstValue("Referrer-Policy")).contains("no-referrer");
        assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(response.headers().firstValue("Cache-Control")).contains("private, no-store");
        assertThat(response.headers().firstValue("Content-Security-Policy"))
                .contains("default-src 'none'; style-src 'unsafe-inline'; sandbox");
        assertThat(response.headers().firstValue("Server")).isEmpty();
    }

    @Test
    void anInlinePdfIsShownThroughTheRelay() throws Exception {
        byte[] content = randomBytes(1024);
        StorageKey key = store(content, "application/pdf");

        DownloadUrl url = asClinic(() ->
                storage.downloadUrl(key, "informe-2026-12-11.pdf", "application/pdf", DownloadDisposition.INLINE));
        HttpResponse<byte[]> response = get(url.uri());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(content);
        assertThat(response.headers().firstValue("Content-Disposition"))
                .contains("inline; filename=\"informe-2026-12-11.pdf\"");
        // The browser's PDF viewer has to run: no CSP for a PDF.
        assertThat(response.headers().firstValue("Content-Security-Policy")).isEmpty();
    }

    /**
     * The browser's PDF viewer may read a large PDF in parts, with Range requests on the URL of the viewer, which works
     * for the longest lifetime (M05-T05): SeaweedFS answers them through the relay, and the relay accepts that lifetime.
     */
    @Test
    void theViewerReadsAPdfInPartsThroughTheRelay() throws Exception {
        byte[] content = randomBytes(4096);
        StorageKey key = store(content, "application/pdf");
        DownloadUrl url = asClinic(() -> storage.downloadUrl(
                key,
                "informe-2026-12-11.pdf",
                "application/pdf",
                DownloadDisposition.INLINE,
                DownloadUrlLifetime.MAXIMUM));
        assertThat(url.uri().getRawQuery()).contains("X-Amz-Expires=300");

        HttpResponse<byte[]> whole = get(url.uri());
        HttpResponse<byte[]> part = HTTP.send(
                HttpRequest.newBuilder(url.uri())
                        .header("Range", "bytes=1000-1999")
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());

        assertThat(whole.statusCode()).isEqualTo(200);
        assertThat(whole.headers().firstValue("Accept-Ranges")).contains("bytes");
        assertThat(part.statusCode()).isEqualTo(206);
        assertThat(part.headers().firstValue("Content-Range")).contains("bytes 1000-1999/4096");
        assertThat(part.body()).isEqualTo(Arrays.copyOfRange(content, 1000, 2000));
        assertThat(part.headers().firstValue("Cache-Control")).contains("private, no-store");
    }

    /** The relay lets the shape through, and SeaweedFS still checks the signature. */
    @Test
    void aUrlWithAnotherSignatureIsRefusedBySeaweedFs() throws Exception {
        StorageKey key = store(randomBytes(64), "image/jpeg");
        String signed = asClinic(
                        () -> storage.downloadUrl(key, DOWNLOAD_NAME, "image/jpeg", DownloadDisposition.ATTACHMENT))
                .uri()
                .toString();
        Matcher signature = Pattern.compile("X-Amz-Signature=([0-9a-f]{64})$").matcher(signed);
        assertThat(signature.find()).as("the signature ends the query string").isTrue();
        String other = signed.substring(0, signature.start(1)) + "0".repeat(64);

        HttpResponse<byte[]> response = get(URI.create(other));

        assertThat(response.statusCode()).isEqualTo(403);
    }

    /**
     * The clean copy of a clinic's logo (M05-T06) as {@link ClinicLogoRecords} signs it: shown, as {@code image/png},
     * with the closed CSP of an image. The file as uploaded, never checked, is refused even with a valid signature.
     */
    @Test
    void theCleanCopyOfALogoIsShownThroughTheRelayAndTheUploadedFileNever() throws Exception {
        byte[] png = TestLogos.png(16, 16);
        UUID content = UUID.randomUUID();
        StorageKey clean = asClinic(() -> StorageKey.forLogo(content));
        StorageKey uploaded = asClinic(() -> StorageKey.forLogoUpload(content));
        asClinic(() -> storage.store(clean, new ByteArrayInputStream(png), png.length, "image/png"));
        asClinic(() -> storage.store(uploaded, new ByteArrayInputStream(png), png.length, "image/png"));

        HttpResponse<byte[]> shown = get(asClinic(() -> storage.downloadUrl(
                        clean, ClinicLogoRecords.DOWNLOAD_NAME, "image/png", DownloadDisposition.INLINE))
                .uri());
        HttpResponse<byte[]> refused = get(asClinic(() -> storage.downloadUrl(
                        uploaded, ClinicLogoRecords.DOWNLOAD_NAME, "image/png", DownloadDisposition.INLINE))
                .uri());

        assertThat(shown.statusCode()).isEqualTo(200);
        assertThat(shown.body()).isEqualTo(png);
        assertThat(shown.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(shown.headers().firstValue("Content-Disposition")).contains("inline; filename=\"logo.png\"");
        assertThat(shown.headers().firstValue("Content-Security-Policy"))
                .contains("default-src 'none'; style-src 'unsafe-inline'; sandbox");
        assertThat(refused.statusCode()).isEqualTo(404);
        assertThat(refused.body()).isEmpty();
    }

    /** Criterion of M05-T03: «Una URL caducada no funciona», through the relay as a browser reaches it. */
    @Test
    void anExpiredUrlDoesNotWorkThroughTheRelay() throws Exception {
        StorageKey key = store(randomBytes(64), "image/jpeg");
        DocumentStorage shortLived = storage(properties(Duration.ofSeconds(15)));
        URI url = asClinic(
                        () -> shortLived.downloadUrl(key, DOWNLOAD_NAME, "image/jpeg", DownloadDisposition.ATTACHMENT))
                .uri();
        // It works before it expires: the 403 below is its expiry, not another refusal.
        assertThat(get(url).statusCode()).isEqualTo(200);

        // SeaweedFS decides with its own clock, which may run behind the host's: wait until it refuses the URL,
        // within a margin far above any usual drift, instead of a fixed sleep.
        long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
        int status = get(url).statusCode();
        while (status != 403 && System.nanoTime() < deadline) {
            Thread.sleep(Duration.ofMillis(500));
            status = get(url).statusCode();
        }

        assertThat(status).isEqualTo(403);
    }

    private static S3StorageProperties properties(Duration ttl) {
        return new S3StorageProperties(
                backendEndpoint,
                publicEndpoint,
                "us-east-1",
                BUCKET,
                TestSeaweedFsContainer.ACCESS_KEY,
                TestSeaweedFsContainer.SECRET_KEY,
                true,
                ttl,
                DataSize.ofMegabytes(10));
    }

    private static DocumentStorage storage(S3StorageProperties properties) {
        S3Client client = S3StorageConfiguration.client(properties);
        S3Presigner signer = S3StorageConfiguration.presigner(properties);
        CLIENTS.add(client);
        CLIENTS.add(signer);
        return new S3DocumentStorage(client, signer, properties);
    }

    /** The image of the proxy and of the relay in the test environment, never another. */
    private static DockerImageName caddyImage() {
        try {
            String image = Files.readAllLines(INFRA.resolve("imagenes.env")).stream()
                    .filter(line -> line.startsWith("CADDY_IMAGE="))
                    .reduce((first, last) -> last)
                    .orElseThrow()
                    .substring("CADDY_IMAGE=".length());
            return DockerImageName.parse(image);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static StorageKey store(byte[] content, String contentType) {
        StorageKey key = asClinic(() -> StorageKey.forDocument(UUID.randomUUID(), UUID.randomUUID()));
        asClinic(() -> storage.store(key, new ByteArrayInputStream(content), content.length, contentType));
        return key;
    }

    private static HttpResponse<byte[]> get(URI uri) throws IOException, InterruptedException {
        return HTTP.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        ThreadLocalRandom.current().nextBytes(bytes);
        return bytes;
    }

    private static <T> T asClinic(Supplier<T> action) {
        return TenantContext.callAs(CLINIC, action::get);
    }
}
