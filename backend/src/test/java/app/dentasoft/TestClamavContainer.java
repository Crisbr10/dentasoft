package app.dentasoft;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

/**
 * {@code clamd} for the tests of the antivirus (M05-T02, ADR 0033), with the image of the test environment ({@code
 * infra/staging/imagenes.env}). Without {@code freshclam} and with no downloaded signatures, so it starts in seconds
 * and with little memory: it recognizes EICAR by the signature built into ClamAV ({@code Eicar-Signature}), also
 * inside a PDF, and needs one database file to start, which only knows EICAR too.
 *
 * <p>A second file, a body signature ({@code .ndb}, {@code Dentasoft.Test.EICAR.Body}), finds EICAR anywhere in a file,
 * such as appended to an image (M05-T06): the built-in one does not look there. It exists only in this test container,
 * never in the image or the configuration of an environment.
 *
 * <p>Started once for the whole run and shared.
 */
public final class TestClamavContainer {

    public static final DockerImageName CLAMAV_IMAGE = DockerImageName.parse(
            "clamav/clamav:1.5.5@sha256:64e30c0bf976198024deb3dc6d5cfe2485fb969c0f73549ba0fdb364b9469614");

    public static final int CLAMD_PORT = 3310;

    private static GenericContainer<?> container;

    private TestClamavContainer() {}

    /** The container, started on first use. */
    public static synchronized GenericContainer<?> container() {
        if (container == null) {
            byte[] eicar = TestEicar.file();
            // A SHA-256 hash signature (.hsb): CodeQL flags MD5, which an .hdb signature would need.
            String database = sha256(eicar) + ":" + eicar.length + ":Dentasoft.Test.EICAR\n";
            GenericContainer<?> clamav = new GenericContainer<>(CLAMAV_IMAGE)
                    .withEnv("CLAMAV_NO_FRESHCLAMD", "true")
                    .withCopyToContainer(
                            Transferable.of(database.getBytes(StandardCharsets.US_ASCII), 0644),
                            "/var/lib/clamav/dentasoft-test.hsb")
                    // Name:TargetType:Offset:HexSignature; any type (0), anywhere (*).
                    .withCopyToContainer(
                            Transferable.of(
                                    ("Dentasoft.Test.EICAR.Body:0:*:"
                                                    + HexFormat.of().formatHex(eicar) + "\n")
                                            .getBytes(StandardCharsets.US_ASCII),
                                    0644),
                            "/var/lib/clamav/dentasoft-test.ndb")
                    .withExposedPorts(CLAMD_PORT)
                    .waitingFor(Wait.forLogMessage(".*clamd started.*", 1).withStartupTimeout(Duration.ofMinutes(3)));
            clamav.start();
            // Stops it at JVM exit even where the Testcontainers reaper (Ryuk) is disabled.
            Runtime.getRuntime().addShutdownHook(new Thread(clamav::stop, "clamav-test-container-stop"));
            container = clamav;
        }
        return container;
    }

    public static String host() {
        return container().getHost();
    }

    public static int port() {
        return container().getMappedPort(CLAMD_PORT);
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
