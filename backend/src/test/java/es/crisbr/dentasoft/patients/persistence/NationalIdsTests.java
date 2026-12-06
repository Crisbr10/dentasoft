package es.crisbr.dentasoft.patients.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.shared.EncryptionContext;
import es.crisbr.dentasoft.shared.TestCrypto;
import es.crisbr.dentasoft.tenancy.NoActiveClinicException;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NationalIdsTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();

    /** Invented: zeros, with the letter that makes it well formed. */
    private static final String DOCUMENT = "X0000000T";

    private final NationalIds nationalIds = new NationalIds(TestCrypto.blindIndex());

    @Test
    void howADocumentIsTypedDoesNotMatter() {
        IndexedNationalId stored = TenantContext.callAs(CLINIC_A, () -> nationalIds.of(DOCUMENT));

        assertThat(stored.value()).isEqualTo(DOCUMENT);
        for (String typed : new String[] {"x0000000t", " X-0000000-T ", "X.0000000.T", "x 0000000\tt"}) {
            IndexedNationalId other = TenantContext.callAs(CLINIC_A, () -> nationalIds.of(typed));
            assertThat(other.value()).as(typed).isEqualTo(DOCUMENT);
            assertThat(other.hash()).as(typed).isEqualTo(stored.hash());
            assertThat(TenantContext.<String, RuntimeException>callAs(CLINIC_A, () -> nationalIds.hashOf(typed)))
                    .as(typed)
                    .isEqualTo(stored.hash());
        }
    }

    @Test
    void theIndexOfADocumentDependsOnTheClinic() {
        String inA = TenantContext.callAs(CLINIC_A, () -> nationalIds.hashOf(DOCUMENT));
        String inB = TenantContext.callAs(CLINIC_B, () -> nationalIds.hashOf(DOCUMENT));

        assertThat(inA).matches("[0-9a-f]{64}").isNotEqualTo(inB);
    }

    @Test
    void withoutAnActiveClinicThereIsNoIndex() {
        assertThatExceptionOfType(NoActiveClinicException.class).isThrownBy(() -> nationalIds.of(DOCUMENT));
        assertThatExceptionOfType(NoActiveClinicException.class).isThrownBy(() -> nationalIds.hashOf(DOCUMENT));
    }

    @Test
    void aDocumentWithNothingInItIsRefusedWithoutRepeatingIt() {
        for (String empty : new String[] {"", "  ", " -. "}) {
            assertThatExceptionOfType(IllegalArgumentException.class)
                    .as(empty)
                    .isThrownBy(() -> TenantContext.callAs(CLINIC_A, () -> nationalIds.of(empty)));
        }
    }

    @Test
    void itsTextNeverShowsTheDocument() {
        IndexedNationalId stored = TenantContext.callAs(CLINIC_A, () -> nationalIds.of(DOCUMENT));

        assertThat(stored.toString()).doesNotContain(DOCUMENT).doesNotContain(stored.hash());
    }

    /** The column the index is computed for is the one the document is encrypted for. */
    @Test
    void theIndexIsOfTheNationalIdColumn() {
        assertThat(NationalIds.COLUMN).isEqualTo("patient.national_id");
        assertThat(TenantContext.<String, RuntimeException>callAs(CLINIC_A, () -> nationalIds.hashOf(DOCUMENT)))
                .isEqualTo(TestCrypto.blindIndex().of(DOCUMENT, new EncryptionContext(CLINIC_A, NationalIds.COLUMN)));
    }
}
