package es.crisbr.dentasoft.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.shared.EncryptionContext;
import es.crisbr.dentasoft.shared.FieldCipher;
import es.crisbr.dentasoft.shared.FieldDecryptionException;
import es.crisbr.dentasoft.shared.TestCrypto;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EncryptedStringConverterTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final String PLAINTEXT = "Alergia inventada a la penicilina";

    private final FieldCipher cipher = TestCrypto.cipher();
    private final EncryptedStringConverter notes = new Converter(cipher, "allergy.notes");
    private final EncryptedStringConverter substance = new Converter(cipher, "allergy.substance");

    @Test
    void anEmptyColumnIsAnEmptyAttribute() {
        // No clinic needed: there is nothing to encrypt.
        assertThat(notes.convertToDatabaseColumn(null)).isNull();
        assertThat(notes.convertToEntityAttribute(null)).isNull();
    }

    @Test
    void encryptsForTheActiveClinicAndItsColumn() {
        String stored = TenantContext.callAs(CLINIC_A, () -> notes.convertToDatabaseColumn(PLAINTEXT));

        assertThat(stored).doesNotContain(PLAINTEXT);
        assertThat(cipher.decrypt(stored, new EncryptionContext(CLINIC_A, "allergy.notes")))
                .isEqualTo(PLAINTEXT);
        assertThat(TenantContext.<String, RuntimeException>callAs(
                        CLINIC_A, () -> notes.convertToEntityAttribute(stored)))
                .isEqualTo(PLAINTEXT);
    }

    @Test
    void aValueOfAnotherClinicIsNotDecrypted() {
        String stored = TenantContext.callAs(CLINIC_A, () -> notes.convertToDatabaseColumn(PLAINTEXT));

        assertThatExceptionOfType(FieldDecryptionException.class)
                .isThrownBy(() -> TenantContext.callAs(CLINIC_B, () -> notes.convertToEntityAttribute(stored)));
    }

    @Test
    void aValueOfAnotherColumnIsNotDecrypted() {
        String stored = TenantContext.callAs(CLINIC_A, () -> notes.convertToDatabaseColumn(PLAINTEXT));

        assertThatExceptionOfType(FieldDecryptionException.class)
                .isThrownBy(() -> TenantContext.callAs(CLINIC_A, () -> substance.convertToEntityAttribute(stored)));
    }

    @Test
    void withoutAnActiveClinicNothingIsEncryptedNorDecrypted() {
        String stored = TenantContext.callAs(CLINIC_A, () -> notes.convertToDatabaseColumn(PLAINTEXT));

        assertThatExceptionOfType(NoActiveClinicException.class)
                .isThrownBy(() -> notes.convertToDatabaseColumn(PLAINTEXT));
        assertThatExceptionOfType(NoActiveClinicException.class)
                .isThrownBy(() -> notes.convertToEntityAttribute(stored));
    }

    private static final class Converter extends EncryptedStringConverter {
        Converter(FieldCipher cipher, String column) {
            super(cipher, column);
        }
    }
}
