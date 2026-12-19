package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import app.dentasoft.patients.PatientStorage.Destruction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The signature of a destruction's record (M04-T08, ADR 0039): HMAC-SHA256 with {@code DENTASOFT_ERASURE_RECORD_KEY}
 * over the record without it, appended as its last field. {@code infra/staging/reaplicar-destrucciones.sh} verifies it
 * before reapplying anything.
 */
class ErasureRecordSignatureTests {

    /**
     * Test-only key: one byte repeated, so nobody takes it for a real one. {@code infra/staging/probar-reaplicar.sh}
     * checks the same vector, so the backend and the script cannot drift apart.
     */
    static final String VECTOR_KEY = "0e".repeat(32);

    static final String VECTOR_RECORD = "{\"erasureId\":\"0190d1a2-0000-7000-8000-000000000001\","
            + "\"clinicId\":\"0190d1a2-0000-7000-8000-000000000002\","
            + "\"patientId\":\"0190d1a2-0000-7000-8000-000000000003\","
            + "\"legalBasis\":\"RETENTION_EXPIRED\",\"lastCareDate\":\"2010-03-01\",\"retentionYears\":15,"
            + "\"eligibleFrom\":\"2025-03-01\",\"blockedAt\":\"2026-06-01T09:30:00.123456Z\","
            + "\"blockedBy\":\"0190d1a2-0000-7000-8000-000000000004\",\"blockingMonths\":6,"
            + "\"destroyedAt\":\"2026-12-18T10:15:30.654321Z\","
            + "\"destroyedBy\":\"0190d1a2-0000-7000-8000-000000000005\","
            + "\"signature\":\"f6ed1e43fdc336cf43096d84e2ddf58b119389d84799064d5274f58945feb90f\"}";

    @Test
    void signsTheRecordAsTheVectorSays() {
        ErasureRecordProperties properties = new ErasureRecordProperties(VECTOR_KEY);

        byte[] record = S3PatientStorage.signedJson(id(2), vectorDestruction(), properties.secret());

        assertThat(new String(record, StandardCharsets.UTF_8)).isEqualTo(VECTOR_RECORD);
    }

    @Test
    void anotherKeyGivesAnotherSignature() {
        ErasureRecordProperties other = new ErasureRecordProperties("0f".repeat(32));

        byte[] record = S3PatientStorage.signedJson(id(2), vectorDestruction(), other.secret());

        assertThat(new String(record, StandardCharsets.UTF_8)).isNotEqualTo(VECTOR_RECORD);
    }

    @Test
    void theKeyIsRequiredAndNamedWithoutRepeatingIt() {
        for (String key : new String[] {null, "", "  "}) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new ErasureRecordProperties(key))
                    .withMessageContaining("DENTASOFT_ERASURE_RECORD_KEY");
        }
        for (String key : new String[] {"0e".repeat(31), "zz" + "0e".repeat(31), "0e".repeat(33)}) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new ErasureRecordProperties(key))
                    .withMessageContaining("DENTASOFT_ERASURE_RECORD_KEY")
                    .withMessageNotContaining(key);
        }
    }

    @Test
    void neverShowsTheKey() {
        assertThat(new ErasureRecordProperties(VECTOR_KEY).toString()).doesNotContain(VECTOR_KEY);
    }

    private static Destruction vectorDestruction() {
        return new Destruction(
                id(1),
                id(3),
                "RETENTION_EXPIRED",
                LocalDate.parse("2010-03-01"),
                15,
                LocalDate.parse("2025-03-01"),
                Instant.parse("2026-06-01T09:30:00.123456Z"),
                id(4),
                6,
                Instant.parse("2026-12-18T10:15:30.654321Z"),
                id(5));
    }

    private static UUID id(int n) {
        return UUID.fromString("0190d1a2-0000-7000-8000-%012d".formatted(n));
    }
}
