package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.dentasoft.TestSeaweedFsContainer;
import app.dentasoft.documents.DocumentStorage;
import app.dentasoft.documents.DocumentStorageException;
import app.dentasoft.documents.DocumentTooLargeException;
import app.dentasoft.documents.DownloadDisposition;
import app.dentasoft.documents.DownloadUrl;
import app.dentasoft.documents.DownloadUrlLifetime;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.StoredObject;
import app.dentasoft.documents.StoredObjectNotFoundException;
import app.dentasoft.tenancy.TenantContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Random;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.util.unit.DataSize;
import org.testcontainers.containers.Container.ExecResult;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * {@link S3DocumentStorage} against SeaweedFS, the same image as {@code infra/} (M05-T01). Data is invented: random
 * bytes and test identifiers.
 */
class S3DocumentStorageTests {

    private static final String BUCKET = "dentasoft-test-documents";
    private static final UUID CLINIC_A = UUID.randomUUID();
    private static final UUID CLINIC_B = UUID.randomUUID();
    private static final String DOWNLOAD_NAME = "radiografia-2026-12-07.jpg";

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static S3StorageProperties properties;
    private static S3Client s3;
    private static S3Presigner presigner;
    private static DocumentStorage storage;

    @BeforeAll
    static void startStorage() {
        properties = properties(TestSeaweedFsContainer.SECRET_KEY, Duration.ofMinutes(5), DataSize.ofMegabytes(10));
        s3 = S3StorageConfiguration.client(properties);
        presigner = S3StorageConfiguration.presigner(properties);
        storage = new S3DocumentStorage(s3, presigner, properties);
        try {
            s3.createBucket(create -> create.bucket(BUCKET));
        } catch (BucketAlreadyOwnedByYouException e) {
            // Created by an earlier test class of the same run.
        }
    }

    @AfterAll
    static void closeClients() {
        s3.close();
        presigner.close();
    }

    @Test
    void storesTheContentAsItIsAndReturnsItsSha256() throws Exception {
        byte[] content = randomBytes(300 * 1024); // above the 128 KB the SDK buffers for retries
        StorageKey key = newKey(CLINIC_A);

        StoredObject stored =
                asClinic(CLINIC_A, () -> storage.store(key, stream(content), content.length, "image/jpeg"));

        assertThat(stored.key()).isEqualTo(key);
        assertThat(stored.sizeBytes()).isEqualTo(content.length);
        assertThat(stored.sha256()).isEqualTo(sha256(content));
        try (InputStream read = asClinic(CLINIC_A, () -> storage.open(key))) {
            assertThat(read.readAllBytes()).isEqualTo(content);
        }
        HeadObjectResponse head = head(key);
        assertThat(head.contentType()).isEqualTo("image/jpeg");
        assertThat(head.contentLength()).isEqualTo(content.length);
        assertThat(s3.headObject(h -> h.bucket(BUCKET).key(key.value()).checksumMode(ChecksumMode.ENABLED))
                        .checksumSHA256())
                .as("the storage checked and kept the SHA-256 sent with the content")
                .isEqualTo(Base64.getEncoder().encodeToString(HexFormat.of().parseHex(stored.sha256())));
    }

    @Test
    void encryptsEveryObjectAtRest() throws Exception {
        String marker = "DENTASOFT-PLAINTEXT-" + UUID.randomUUID();
        StorageKey key = newKey(CLINIC_A);
        byte[] content = withMarker(marker);
        asClinic(CLINIC_A, () -> storage.store(key, stream(content), content.length, "application/octet-stream"));

        assertThat(head(key).serverSideEncryption()).isEqualTo(ServerSideEncryption.AES256);
        assertThat(dataDirectoryContains(marker))
                .as("the marker is not in SeaweedFS's files")
                .isFalse();

        // Control: the same search finds an object stored without encryption, so the check above means something.
        String plainMarker = "DENTASOFT-PLAINTEXT-" + UUID.randomUUID();
        s3.putObject(
                put -> put.bucket(BUCKET).key("control/" + plainMarker),
                RequestBody.fromBytes(withMarker(plainMarker)));
        assertThat(dataDirectoryContains(plainMarker)).isTrue();
    }

    @Test
    void theBucketRefusesRequestsWithoutSignature() throws Exception {
        StorageKey key = storeSample(CLINIC_A);

        HttpResponse<byte[]> response = get(URI.create(TestSeaweedFsContainer.endpoint() + "/" + BUCKET + "/" + key));

        assertThat(response.statusCode()).isEqualTo(403);
    }

    @Test
    void downloadUrlServesTheObjectAsANamedAttachment() throws Exception {
        byte[] content = randomBytes(2048);
        StorageKey key = newKey(CLINIC_A);
        asClinic(CLINIC_A, () -> storage.store(key, stream(content), content.length, "image/png"));

        DownloadUrl url = asClinic(
                CLINIC_A, () -> storage.downloadUrl(key, DOWNLOAD_NAME, "image/jpeg", DownloadDisposition.ATTACHMENT));
        HttpResponse<byte[]> response = get(url.uri());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(content);
        assertThat(response.headers().firstValue("Content-Disposition"))
                .contains("attachment; filename=\"" + DOWNLOAD_NAME + "\"");
        assertThat(response.headers().firstValue("Content-Type")).contains("image/jpeg");
        assertThat(url.expiresAt())
                .isBetween(
                        java.time.Instant.now().plus(Duration.ofMinutes(4)),
                        java.time.Instant.now().plus(Duration.ofMinutes(5)));
        assertThat(url.toString()).doesNotContain(url.uri().toString()).doesNotContain("X-Amz");
    }

    @Test
    void anInlineDownloadUrlServesTheObjectToBeShown() throws Exception {
        byte[] content = randomBytes(512);
        StorageKey key = newKey(CLINIC_A);
        asClinic(CLINIC_A, () -> storage.store(key, stream(content), content.length, "application/pdf"));

        DownloadUrl url = asClinic(
                CLINIC_A, () -> storage.downloadUrl(key, DOWNLOAD_NAME, "application/pdf", DownloadDisposition.INLINE));
        HttpResponse<byte[]> response = get(url.uri());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(content);
        assertThat(response.headers().firstValue("Content-Disposition"))
                .contains("inline; filename=\"" + DOWNLOAD_NAME + "\"");
        assertThat(response.headers().firstValue("Content-Type")).contains("application/pdf");
    }

    @Test
    void theLongestLifetimeIsFiveMinutesWhateverTheConfiguredOne() throws Exception {
        S3StorageProperties usualTtl =
                properties(TestSeaweedFsContainer.SECRET_KEY, Duration.ofMinutes(2), DataSize.ofMegabytes(10));
        try (S3Presigner usualPresigner = S3StorageConfiguration.presigner(usualTtl)) {
            DocumentStorage twoMinutes = new S3DocumentStorage(s3, usualPresigner, usualTtl);
            StorageKey key = storeSample(CLINIC_A);
            Instant before = Instant.now();

            DownloadUrl usual = asClinic(
                    CLINIC_A,
                    () -> twoMinutes.downloadUrl(
                            key, DOWNLOAD_NAME, "image/jpeg", DownloadDisposition.INLINE, DownloadUrlLifetime.DEFAULT));
            DownloadUrl longest = asClinic(
                    CLINIC_A,
                    () -> twoMinutes.downloadUrl(
                            key, DOWNLOAD_NAME, "image/jpeg", DownloadDisposition.INLINE, DownloadUrlLifetime.MAXIMUM));

            assertThat(usual.uri().getRawQuery()).contains("X-Amz-Expires=120");
            assertThat(longest.uri().getRawQuery()).contains("X-Amz-Expires=300");
            assertThat(longest.expiresAt())
                    .isBetween(before.plusSeconds(299), Instant.now().plusSeconds(301));
            assertThat(get(longest.uri()).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void theNameAndTypeArePartOfTheSignature() throws Exception {
        StorageKey key = storeSample(CLINIC_A);
        String signed = asClinic(
                        CLINIC_A,
                        () -> storage.downloadUrl(key, DOWNLOAD_NAME, "image/jpeg", DownloadDisposition.ATTACHMENT))
                .uri()
                .toString();

        String otherName = signed.replace(
                URLEncoder.encode(DOWNLOAD_NAME, StandardCharsets.UTF_8).replace("+", "%20"), "otro-nombre.jpg");
        String otherType = signed.replace("image%2Fjpeg", "text%2Fhtml");

        assertThat(otherName).isNotEqualTo(signed);
        assertThat(otherType).isNotEqualTo(signed);
        assertThat(get(URI.create(otherName)).statusCode()).isEqualTo(403);
        assertThat(get(URI.create(otherType)).statusCode()).isEqualTo(403);
    }

    @Test
    void downloadUrlOnlyDownloads() throws Exception {
        StorageKey key = storeSample(CLINIC_A);
        URI url = asClinic(
                        CLINIC_A,
                        () -> storage.downloadUrl(key, DOWNLOAD_NAME, "image/jpeg", DownloadDisposition.ATTACHMENT))
                .uri();

        HttpResponse<byte[]> put = HTTP.send(
                HttpRequest.newBuilder(url)
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(randomBytes(16)))
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());

        assertThat(put.statusCode()).isEqualTo(403);
    }

    @Test
    void anExpiredDownloadUrlDoesNotWork() throws Exception {
        S3StorageProperties shortLived =
                properties(TestSeaweedFsContainer.SECRET_KEY, Duration.ofSeconds(1), DataSize.ofMegabytes(10));
        try (S3Presigner shortPresigner = S3StorageConfiguration.presigner(shortLived)) {
            DocumentStorage shortStorage = new S3DocumentStorage(s3, shortPresigner, shortLived);
            StorageKey key = storeSample(CLINIC_A);
            URI url = asClinic(
                            CLINIC_A,
                            () -> shortStorage.downloadUrl(
                                    key, DOWNLOAD_NAME, "image/jpeg", DownloadDisposition.ATTACHMENT))
                    .uri();

            // SeaweedFS decides with its own clock, which may run behind the host's: wait until it refuses the URL,
            // within a margin far above any usual drift, instead of a fixed sleep.
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            int status = get(url).statusCode();
            while (status != 403 && System.nanoTime() < deadline) {
                Thread.sleep(Duration.ofMillis(500));
                status = get(url).statusCode();
            }

            assertThat(status).isEqualTo(403);
        }
    }

    @Test
    void refusesKeysOfAnotherClinic() {
        StorageKey keyOfA = storeSample(CLINIC_A);
        StorageKey newKeyOfA = newKey(CLINIC_A);
        byte[] content = randomBytes(64);

        assertThatThrownBy(() -> asClinic(CLINIC_B, () -> storage.open(keyOfA)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> asClinic(
                        CLINIC_B,
                        () -> storage.downloadUrl(keyOfA, DOWNLOAD_NAME, "image/jpeg", DownloadDisposition.ATTACHMENT)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> asClinic(
                        CLINIC_B, () -> storage.store(newKeyOfA, stream(content), content.length, "image/jpeg")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(exists(newKeyOfA)).isFalse();
    }

    /** Above and below the 128 KB the SDK can buffer and replay on a retry. */
    @ParameterizedTest
    @ValueSource(ints = {200 * 1024, 10})
    void storesNothingWhenTheContentIsShorterOrLongerThanDeclared(int size) {
        byte[] content = randomBytes(size);
        StorageKey shorter = newKey(CLINIC_A);
        StorageKey longer = newKey(CLINIC_A);

        assertThatThrownBy(() -> asClinic(
                        CLINIC_A, () -> storage.store(shorter, stream(content), content.length + 1L, "image/jpeg")))
                .isInstanceOf(DocumentStorageException.class);
        assertThatThrownBy(() -> asClinic(
                        CLINIC_A, () -> storage.store(longer, stream(content), content.length - 1L, "image/jpeg")))
                .isInstanceOf(DocumentStorageException.class);

        assertThat(exists(shorter)).isFalse();
        assertThat(exists(longer)).isFalse();
    }

    @Test
    void refusesADocumentAboveTheLimitWithoutReadingIt() {
        S3StorageProperties small =
                properties(TestSeaweedFsContainer.SECRET_KEY, Duration.ofMinutes(5), DataSize.ofKilobytes(1));
        DocumentStorage smallStorage = new S3DocumentStorage(s3, presigner, small);
        ByteArrayInputStream content = stream(randomBytes(1025));
        StorageKey key = newKey(CLINIC_A);

        assertThatThrownBy(() -> asClinic(CLINIC_A, () -> smallStorage.store(key, content, 1025, "image/jpeg")))
                .isInstanceOfSatisfying(
                        DocumentTooLargeException.class,
                        e -> assertThat(e.maxBytes()).isEqualTo(1024));
        assertThat(content.available()).as("nothing was read").isEqualTo(1025);
        assertThat(exists(key)).isFalse();
    }

    @Test
    void neverReplacesStoredContent() throws Exception {
        byte[] first = randomBytes(512);
        byte[] second = randomBytes(512);
        StorageKey key = newKey(CLINIC_A);
        asClinic(CLINIC_A, () -> storage.store(key, stream(first), first.length, "image/jpeg"));

        assertThatThrownBy(
                        () -> asClinic(CLINIC_A, () -> storage.store(key, stream(second), second.length, "image/jpeg")))
                .isInstanceOf(DocumentStorageException.class)
                .cause()
                .isInstanceOfSatisfying(
                        S3Exception.class,
                        e -> assertThat(e.statusCode())
                                .as("412 Precondition Failed, from If-None-Match")
                                .isEqualTo(412));
        try (InputStream read = asClinic(CLINIC_A, () -> storage.open(key))) {
            assertThat(read.readAllBytes()).isEqualTo(first);
        }
    }

    @Test
    void refusesEmptyDocumentsAndVagueTypes() {
        StorageKey key = newKey(CLINIC_A);

        assertThatThrownBy(() -> asClinic(CLINIC_A, () -> storage.store(key, stream(new byte[0]), 0, "image/jpeg")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> asClinic(CLINIC_A, () -> storage.store(key, stream(randomBytes(8)), 8, "image/*")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(exists(key)).isFalse();
    }

    @Test
    void wrongCredentialsAreRefused() {
        S3StorageProperties wrong =
                properties("not-the-secret-key-0123456789", Duration.ofMinutes(5), DataSize.ofMegabytes(10));
        try (S3Client wrongClient = S3StorageConfiguration.client(wrong)) {
            DocumentStorage wrongStorage = new S3DocumentStorage(wrongClient, presigner, wrong);
            StorageKey key = newKey(CLINIC_A);
            byte[] content = randomBytes(64);

            assertThatThrownBy(() -> asClinic(
                            CLINIC_A, () -> wrongStorage.store(key, stream(content), content.length, "image/jpeg")))
                    .isInstanceOf(DocumentStorageException.class);
            assertThat(exists(key)).isFalse();
        }
    }

    @Test
    void openingAMissingObjectSaysSo() {
        StorageKey key = newKey(CLINIC_A);

        assertThatThrownBy(() -> asClinic(CLINIC_A, () -> storage.open(key)))
                .isInstanceOf(StoredObjectNotFoundException.class);
    }

    @Test
    void downloadNamesAreNeutralGeneratedNames() {
        StorageKey key = storeSample(CLINIC_A);

        for (String name : new String[] {"Ana García.pdf", "../informe.pdf", "", ".oculto", "a".repeat(101), "a\"b"}) {
            assertThatThrownBy(() -> asClinic(
                            CLINIC_A,
                            () -> storage.downloadUrl(key, name, "application/pdf", DownloadDisposition.ATTACHMENT)))
                    .as(name)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void offersNoWayToDeleteContent() {
        assertThat(Arrays.stream(DocumentStorage.class.getMethods())
                        .map(Method::getName)
                        .distinct())
                .containsExactlyInAnyOrder("store", "open", "downloadUrl");
    }

    private static S3StorageProperties properties(String secretKey, Duration ttl, DataSize maxObjectSize) {
        return new S3StorageProperties(
                TestSeaweedFsContainer.endpoint(),
                null,
                "us-east-1",
                BUCKET,
                TestSeaweedFsContainer.ACCESS_KEY,
                secretKey,
                true,
                ttl,
                maxObjectSize);
    }

    private static StorageKey storeSample(UUID clinic) {
        byte[] content = randomBytes(256);
        StorageKey key = newKey(clinic);
        asClinic(clinic, () -> storage.store(key, stream(content), content.length, "image/jpeg"));
        return key;
    }

    private static StorageKey newKey(UUID clinic) {
        return asClinic(clinic, () -> StorageKey.forDocument(UUID.randomUUID(), UUID.randomUUID()));
    }

    private static <T> T asClinic(UUID clinic, Supplier<T> action) {
        return TenantContext.callAs(clinic, action::get);
    }

    private static HeadObjectResponse head(StorageKey key) {
        return s3.headObject(head -> head.bucket(BUCKET).key(key.value()));
    }

    private static boolean exists(StorageKey key) {
        try {
            head(key);
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    private static HttpResponse<byte[]> get(URI uri) throws IOException, InterruptedException {
        return HTTP.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static boolean dataDirectoryContains(String marker) throws IOException, InterruptedException {
        ExecResult result = TestSeaweedFsContainer.container()
                .execInContainer("grep", "-r", "-l", "-F", marker, TestSeaweedFsContainer.DATA_DIRECTORY);
        if (result.getExitCode() > 1) {
            throw new IllegalStateException("grep failed with exit code " + result.getExitCode());
        }
        return result.getExitCode() == 0;
    }

    /** Random bytes, which SeaweedFS cannot compress, around a marker repeated. */
    private static byte[] withMarker(String marker) {
        byte[] noise = randomBytes(4096);
        byte[] text = (marker + "\n").repeat(16).getBytes(StandardCharsets.US_ASCII);
        byte[] content = Arrays.copyOf(noise, noise.length + text.length);
        System.arraycopy(text, 0, content, noise.length, text.length);
        return content;
    }

    private static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        new Random().nextBytes(bytes);
        return bytes;
    }

    private static ByteArrayInputStream stream(byte[] content) {
        return new ByteArrayInputStream(content);
    }

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }
}
