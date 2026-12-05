package es.crisbr.dentasoft.shared;

import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.TestData;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BlindIndexTests {

    private static final String FIELD_KEYS = "1:" + "01".repeat(32);
    private static final String INDEX_KEY = "0a".repeat(32);

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();

    private static final EncryptionContext NATIONAL_ID = new EncryptionContext(CLINIC_A, "patient.national_id");
    private static final String VALUE = "00000000T";

    private final BlindIndex index = new BlindIndex(new CryptoProperties(FIELD_KEYS, 1, INDEX_KEY));

    @Test
    void theSameValueAlwaysGivesTheSameIndex() {
        assertThat(index.of(VALUE, NATIONAL_ID)).isEqualTo(index.of(VALUE, NATIONAL_ID));
    }

    @Test
    void theIndexIsSixtyFourHexDigitsWithoutTheValue() {
        assertThat(index.of(VALUE, NATIONAL_ID)).matches("[0-9a-f]{64}").doesNotContain(VALUE.toLowerCase());
    }

    @Test
    void differentValuesGiveDifferentIndexes() {
        assertThat(index.of(VALUE, NATIONAL_ID)).isNotEqualTo(index.of("00000001R", NATIONAL_ID));
    }

    /** The same DNI in two clinics cannot be matched by whoever reads both tables. */
    @Test
    void theSameValueInAnotherClinicGivesAnotherIndex() {
        assertThat(index.of(VALUE, NATIONAL_ID))
                .isNotEqualTo(index.of(VALUE, new EncryptionContext(CLINIC_B, "patient.national_id")));
    }

    @Test
    void theSameValueInAnotherColumnGivesAnotherIndex() {
        assertThat(index.of(VALUE, NATIONAL_ID))
                .isNotEqualTo(index.of(VALUE, new EncryptionContext(CLINIC_A, "patient_contact.national_id")));
    }

    @Test
    void anotherKeyGivesAnotherIndex() {
        BlindIndex other = new BlindIndex(new CryptoProperties(FIELD_KEYS, 1, "0b".repeat(32)));

        assertThat(index.of(VALUE, NATIONAL_ID)).isNotEqualTo(other.of(VALUE, NATIONAL_ID));
    }

    @Test
    void neverPrintsItsKey() {
        assertThat(index.toString()).doesNotContain(INDEX_KEY);
    }
}
