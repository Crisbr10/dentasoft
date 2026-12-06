package es.crisbr.dentasoft.shared;

import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.WithTestEnvironment;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * The check of the restore drill ({@code infra/staging/copias/CheckEncryptedFields.java}, run by {@code restaurar.sh})
 * reads what {@link FieldCipher} and {@link BlindIndex} write: it writes the format again so the drill needs only a
 * JDK, and this test keeps the two in step. It also checks that it never prints a key, a stored value nor a decrypted
 * one, and the invented value that {@code probar-copias.sh} restores.
 */
class RestoreDrillCheckTests {

    private static final Path TOOL = Path.of("infra", "staging", "copias", "CheckEncryptedFields.java");
    private static final Path VECTOR = Path.of("infra", "staging", "copias", "campo-cifrado-de-prueba.txt");
    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final String DOCUMENT = "X0000000T";
    private static final String SUBSTANCE = "Sustancia inventada berilo-3361";
    private static final String KEYS = "field-keys=" + WithTestEnvironment.CRYPTO_FIELD_KEYS + "\nblind-index-key="
            + WithTestEnvironment.CRYPTO_BLIND_INDEX_KEY + "\n";
    private static final String OTHER_FIELD_KEY = "1:" + "02".repeat(32);
    /** A value did not decrypt, or its blind index did not match: distinct from the JVM's own failure (1). */
    private static final int MISMATCH = 3;

    private static final int INVALID_INPUT = 2;

    private final FieldCipher cipher = TestCrypto.cipher();
    private final BlindIndex index = TestCrypto.blindIndex();

    private record Result(int exitCode, String output) {}

    @Test
    void valuesOfTheApplicationDecryptAndTheirBlindIndexMatches() throws Exception {
        String document = cipher.encrypt(DOCUMENT, new EncryptionContext(CLINIC_A, "patient.national_id"));
        String hash = index.of(DOCUMENT, new EncryptionContext(CLINIC_A, "patient.national_id"));
        String substance = cipher.encrypt(SUBSTANCE, new EncryptionContext(CLINIC_B, "allergy.substance"));

        Result result = check(KEYS
                + record(CLINIC_A, "patient.national_id", document, hash)
                + record(CLINIC_B, "allergy.substance", substance, ""));

        assertThat(result.exitCode()).isZero();
        assertThat(result.output())
                .contains(
                        "ok   patient.national_id decrypts with these keys",
                        "ok   patient.national_id_hash matches the blind index key",
                        "ok   allergy.substance decrypts with these keys")
                .doesNotContain("FAIL");
        assertShowsNothingSecret(result, document, substance, hash);
    }

    @Test
    void aValueMovedToAnotherColumnOrClinicDoesNotDecrypt() throws Exception {
        String substance = cipher.encrypt(SUBSTANCE, new EncryptionContext(CLINIC_A, "allergy.substance"));

        Result result = check(KEYS
                + record(CLINIC_A, "allergy.notes", substance, "")
                + record(CLINIC_B, "allergy.substance", substance, ""));

        assertThat(result.exitCode()).isEqualTo(MISMATCH);
        assertThat(result.output())
                .contains(
                        "FAIL allergy.notes does not decrypt with these keys",
                        "FAIL allergy.substance does not decrypt with these keys");
        assertShowsNothingSecret(result, substance);
    }

    @Test
    void otherKeysAreFound() throws Exception {
        String document = cipher.encrypt(DOCUMENT, new EncryptionContext(CLINIC_A, "patient.national_id"));
        String hash = index.of(DOCUMENT, new EncryptionContext(CLINIC_A, "patient.national_id"));

        Result otherFieldKey = check("field-keys=" + OTHER_FIELD_KEY + "\nblind-index-key="
                + WithTestEnvironment.CRYPTO_BLIND_INDEX_KEY + "\n"
                + record(CLINIC_A, "patient.national_id", document, hash));
        Result otherIndexKey = check("field-keys=" + WithTestEnvironment.CRYPTO_FIELD_KEYS + "\nblind-index-key="
                + "0b".repeat(32) + "\n" + record(CLINIC_A, "patient.national_id", document, hash));

        assertThat(otherFieldKey.exitCode()).isEqualTo(MISMATCH);
        assertThat(otherFieldKey.output()).contains("FAIL patient.national_id does not decrypt with these keys");
        assertThat(otherIndexKey.exitCode()).isEqualTo(MISMATCH);
        assertThat(otherIndexKey.output())
                .contains("ok   patient.national_id decrypts", "FAIL patient.national_id_hash does not match");
        assertShowsNothingSecret(otherFieldKey, document, hash);
        assertShowsNothingSecret(otherIndexKey, document, hash);
    }

    @Test
    void aValueOfAnOlderKeyVersionDecryptsAfterARotation() throws Exception {
        String document = cipher.encrypt(DOCUMENT, new EncryptionContext(CLINIC_A, "patient.national_id"));

        Result result = check("field-keys=" + "2:" + "02".repeat(32) + "," + WithTestEnvironment.CRYPTO_FIELD_KEYS
                + "\nblind-index-key=" + WithTestEnvironment.CRYPTO_BLIND_INDEX_KEY + "\n"
                + record(CLINIC_A, "patient.national_id", document, ""));

        assertThat(result.exitCode()).isZero();
        assertThat(result.output()).contains("ok   patient.national_id decrypts with these keys");
    }

    @Test
    void keysThatAreMissingOrMalformedAreNamedWithoutTheirValue() throws Exception {
        Result missing = check("blind-index-key=" + WithTestEnvironment.CRYPTO_BLIND_INDEX_KEY + "\n");
        Result malformed = check("field-keys=1:secreto-que-no-se-muestra\nblind-index-key="
                + WithTestEnvironment.CRYPTO_BLIND_INDEX_KEY + "\n");

        assertThat(missing.exitCode()).isEqualTo(INVALID_INPUT);
        assertThat(missing.output()).contains("DENTASOFT_CRYPTO_FIELD_KEYS is missing");
        assertThat(malformed.exitCode()).isEqualTo(INVALID_INPUT);
        assertThat(malformed.output())
                .contains("DENTASOFT_CRYPTO_FIELD_KEYS is not 64 hexadecimal digits")
                .doesNotContain("secreto-que-no-se-muestra");
    }

    @Test
    void anInputLineItDoesNotUnderstandIsNotReportedAsWrongKeys() throws Exception {
        String document = cipher.encrypt(DOCUMENT, new EncryptionContext(CLINIC_A, "patient.national_id"));

        Result result =
                check(KEYS + record(CLINIC_A, "patient.national_id", document, "") + "no-es-una-linea-del-simulacro\n");

        assertThat(result.exitCode()).isEqualTo(INVALID_INPUT);
        assertThat(result.output()).contains("FAIL a line of the input is not").doesNotContain("does not decrypt");
    }

    /** The invented values that probar-copias.sh restores are ones FieldCipher and BlindIndex wrote. */
    @Test
    void theValuesOfTheBackupTestsAreOnesTheApplicationReads() throws Exception {
        Map<String, String> vector = vector();
        assertThat(vector.get("clave_campos")).isEqualTo(WithTestEnvironment.CRYPTO_FIELD_KEYS);
        assertThat(vector.get("clave_indice")).isEqualTo(WithTestEnvironment.CRYPTO_BLIND_INDEX_KEY);
        FieldCipher rotated = new FieldCipher(new CryptoProperties(
                vector.get("clave_campos_rotadas"), 2, WithTestEnvironment.CRYPTO_BLIND_INDEX_KEY));
        EncryptionContext context =
                new EncryptionContext(UUID.fromString(vector.get("clinica")), vector.get("columna"));

        assertThat(cipher.decrypt(vector.get("cifrado"), context)).isEqualTo(vector.get("claro"));
        assertThat(index.of(vector.get("claro"), context)).isEqualTo(vector.get("indice"));
        assertThat(rotated.decrypt(vector.get("cifrado"), context)).isEqualTo(vector.get("claro"));
        assertThat(rotated.decrypt(vector.get("cifrado_v2"), context)).isEqualTo(vector.get("claro_v2"));
        assertThat(index.of(vector.get("claro_v2"), context)).isEqualTo(vector.get("indice_v2"));
        String records = vector.get("clinica") + "|" + vector.get("columna") + "|" + vector.get("cifrado") + "|"
                + vector.get("indice") + "\n" + vector.get("clinica") + "|" + vector.get("columna") + "|"
                + vector.get("cifrado_v2") + "|" + vector.get("indice_v2") + "\n";

        Result withBothVersions = check("field-keys=" + vector.get("clave_campos_rotadas") + "\nblind-index-key="
                + vector.get("clave_indice") + "\n" + records);
        Result withoutTheNewerOne = check(KEYS + records);

        assertThat(withBothVersions.exitCode()).isZero();
        assertThat(withBothVersions.output()).doesNotContain(vector.get("claro"), vector.get("claro_v2"));
        assertThat(withoutTheNewerOne.exitCode()).isEqualTo(MISMATCH);
    }

    private static String record(UUID clinic, String column, String stored, String hash) {
        return clinic + "|" + column + "|" + stored + "|" + hash + "\n";
    }

    private static void assertShowsNothingSecret(Result result, String... stored) {
        assertThat(result.output())
                .doesNotContain(DOCUMENT, SUBSTANCE)
                .doesNotContain(stored)
                .doesNotContain("01".repeat(32), "02".repeat(32), "0a".repeat(32), "0b".repeat(32));
    }

    /** Runs the file with the source launcher of the JDK that runs the tests, as the drill does. */
    private static Result check(String input) throws IOException, InterruptedException {
        String java = ProcessHandle.current().info().command().orElse("java");
        Process process = new ProcessBuilder(
                        java, "-XX:-UsePerfData", repositoryFile(TOOL).toString())
                .redirectErrorStream(true)
                .start();
        // Read on another thread, so that a check that hangs fails the test instead of blocking it.
        CompletableFuture<String> output = CompletableFuture.supplyAsync(() -> {
            try {
                return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        try {
            process.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
            process.getOutputStream().close();
            assertThat(process.waitFor(60, TimeUnit.SECONDS))
                    .as("the check ends")
                    .isTrue();
            return new Result(process.exitValue(), output.join());
        } finally {
            process.destroyForcibly();
        }
    }

    private static Map<String, String> vector() throws IOException {
        Map<String, String> values = new HashMap<>();
        List<String> lines = Files.readAllLines(repositoryFile(VECTOR), StandardCharsets.UTF_8);
        for (String line : lines) {
            int separator = line.indexOf('=');
            if (!line.startsWith("#") && separator > 0) {
                values.put(line.substring(0, separator), line.substring(separator + 1));
            }
        }
        return values;
    }

    /** From backend/ (Maven) or from the repository root (some IDEs). */
    private static Path repositoryFile(Path relative) {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve(relative))) {
                return dir.resolve(relative);
            }
        }
        throw new IllegalStateException(
                relative + " not found from " + Path.of("").toAbsolutePath());
    }
}
