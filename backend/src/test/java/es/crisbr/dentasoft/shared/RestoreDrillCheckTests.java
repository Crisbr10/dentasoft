package es.crisbr.dentasoft.shared;

import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.WithTestEnvironment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

        assertThat(result.exitCode()).isOne();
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

        assertThat(otherFieldKey.exitCode()).isOne();
        assertThat(otherFieldKey.output()).contains("FAIL patient.national_id does not decrypt with these keys");
        assertThat(otherIndexKey.exitCode()).isOne();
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

        assertThat(missing.exitCode()).isEqualTo(2);
        assertThat(missing.output()).contains("DENTASOFT_CRYPTO_FIELD_KEYS is missing");
        assertThat(malformed.exitCode()).isEqualTo(2);
        assertThat(malformed.output())
                .contains("DENTASOFT_CRYPTO_FIELD_KEYS is not 64 hexadecimal digits")
                .doesNotContain("secreto-que-no-se-muestra");
    }

    /** The invented value that probar-copias.sh restores is one FieldCipher and BlindIndex wrote. */
    @Test
    void theValueOfTheBackupTestsIsOneTheApplicationReads() throws Exception {
        Map<String, String> vector = vector();
        assertThat(vector.get("clave_campos")).isEqualTo(WithTestEnvironment.CRYPTO_FIELD_KEYS);
        assertThat(vector.get("clave_indice")).isEqualTo(WithTestEnvironment.CRYPTO_BLIND_INDEX_KEY);
        EncryptionContext context =
                new EncryptionContext(UUID.fromString(vector.get("clinica")), vector.get("columna"));

        assertThat(cipher.decrypt(vector.get("cifrado"), context)).isEqualTo(vector.get("claro"));
        assertThat(index.of(vector.get("claro"), context)).isEqualTo(vector.get("indice"));
        Result result = check(KEYS
                + vector.get("clinica") + "|" + vector.get("columna") + "|" + vector.get("cifrado") + "|"
                + vector.get("indice") + "\n");
        assertThat(result.exitCode()).isZero();
        assertThat(result.output()).doesNotContain(vector.get("claro"));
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
        process.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
        process.getOutputStream().close();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("the check ends").isTrue();
        return new Result(process.exitValue(), output);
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
