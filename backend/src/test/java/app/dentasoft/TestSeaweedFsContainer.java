package app.dentasoft;

import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * SeaweedFS for the tests of document storage, with the same image as {@code infra/} ({@code SEAWEEDFS_IMAGE}) and
 * the same command as {@code infra/compose.yml}. Its S3 API has the admin identity of {@link #ACCESS_KEY} and the
 * master key of SSE-S3 of {@link #SSE_KEK} (ADR 0032), both for tests only.
 *
 * <p>One container is shared by the whole test run and stopped when the JVM exits.
 */
public final class TestSeaweedFsContainer {

    public static final DockerImageName SEAWEEDFS_IMAGE = DockerImageName.parse(
            "chrislusf/seaweedfs:4.55@sha256:7ca46aeae2f223b37e5d91593c17ab37738eec6df6ab69b48a0487f7643342b9");

    public static final String ACCESS_KEY = "test-only-s3-access-key";
    public static final String SECRET_KEY = "test-only-s3-secret-key-0123456789";

    /** One byte repeated, so nobody takes it for a real key. */
    public static final String SSE_KEK = "0b".repeat(32);

    public static final String DATA_DIRECTORY = "/data";

    public static final int S3_PORT = 8333;

    private static GenericContainer<?> container;

    private TestSeaweedFsContainer() {}

    /** The container, started on first use. */
    public static synchronized GenericContainer<?> container() {
        if (container == null) {
            GenericContainer<?> seaweedfs = newContainer();
            seaweedfs.start();
            // Stops it at JVM exit even where the Testcontainers reaper (Ryuk) is disabled.
            Runtime.getRuntime().addShutdownHook(new Thread(seaweedfs::stop, "seaweedfs-test-container-stop"));
            container = seaweedfs;
        }
        return container;
    }

    /**
     * A container of its own, not started, configured as the shared one: for a test that needs it on a network of its
     * own ({@code StorageRelayTests}). The caller starts and stops it.
     */
    public static GenericContainer<?> newContainer() {
        return new GenericContainer<>(SEAWEEDFS_IMAGE)
                .withCommand(
                        "server",
                        "-dir=" + DATA_DIRECTORY,
                        "-s3",
                        "-s3.port=" + S3_PORT,
                        "-master.volumeSizeLimitMB=1024",
                        "-volume.max=0")
                .withEnv("AWS_ACCESS_KEY_ID", ACCESS_KEY)
                .withEnv("AWS_SECRET_ACCESS_KEY", SECRET_KEY)
                .withEnv("WEED_S3_SSE_KEK", SSE_KEK)
                .withExposedPorts(S3_PORT)
                .waitingFor(Wait.forHttp("/healthz").forPort(S3_PORT).withStartupTimeout(Duration.ofMinutes(2)));
    }

    /** The URL of its S3 API, from the host. */
    public static String endpoint() {
        GenericContainer<?> seaweedfs = container();
        return "http://" + seaweedfs.getHost() + ":" + seaweedfs.getMappedPort(S3_PORT);
    }
}
