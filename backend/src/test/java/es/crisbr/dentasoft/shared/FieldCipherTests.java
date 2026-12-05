package es.crisbr.dentasoft.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import es.crisbr.dentasoft.TestData;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FieldCipherTests {

    private static final String KEY_1 = "01".repeat(32);
    private static final String KEY_2 = "02".repeat(32);
    private static final String INDEX_KEY = "0a".repeat(32);

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();

    private static final EncryptionContext NATIONAL_ID = new EncryptionContext(CLINIC_A, "patient.national_id");
    private static final String PLAINTEXT = "00000000T";

    private final FieldCipher cipher = cipher("1:" + KEY_1, 1);

    @Test
    void decryptsWhatItEncrypted() {
        String stored = cipher.encrypt(PLAINTEXT, NATIONAL_ID);

        assertThat(cipher.decrypt(stored, NATIONAL_ID)).isEqualTo(PLAINTEXT);
    }

    @Test
    void theStoredValueCarriesTheKeyVersionAndNotThePlaintext() {
        String stored = cipher.encrypt(PLAINTEXT, NATIONAL_ID);

        assertThat(stored).startsWith("v1:").doesNotContain(PLAINTEXT);
        byte[] bytes = Base64.getDecoder().decode(stored.substring(3));
        assertThat(new String(bytes, StandardCharsets.ISO_8859_1)).doesNotContain(PLAINTEXT);
    }

    @Test
    void theSameValueIsStoredDifferentlyEachTime() {
        assertThat(cipher.encrypt(PLAINTEXT, NATIONAL_ID)).isNotEqualTo(cipher.encrypt(PLAINTEXT, NATIONAL_ID));
    }

    @Test
    void encryptsTheEmptyStringAndNonAsciiText() {
        for (String text : new String[] {"", "Alergia al látex — reacción grave ñ €"}) {
            assertThat(cipher.decrypt(cipher.encrypt(text, NATIONAL_ID), NATIONAL_ID))
                    .isEqualTo(text);
        }
    }

    @Test
    void aValueMovedToAnotherColumnIsNotDecrypted() {
        String stored = cipher.encrypt(PLAINTEXT, NATIONAL_ID);

        assertThatExceptionOfType(FieldDecryptionException.class)
                .isThrownBy(() -> cipher.decrypt(stored, new EncryptionContext(CLINIC_A, "allergy.notes")));
    }

    @Test
    void aValueMovedToAnotherClinicIsNotDecrypted() {
        String stored = cipher.encrypt(PLAINTEXT, NATIONAL_ID);

        assertThatExceptionOfType(FieldDecryptionException.class)
                .isThrownBy(() -> cipher.decrypt(stored, new EncryptionContext(CLINIC_B, "patient.national_id")));
    }

    @Test
    void aValueRelabelledWithAnotherKeyVersionIsNotDecrypted() {
        // Both versions hold the same key: only the version in the authenticated data differs.
        FieldCipher sameKeyTwice = cipher("1:" + KEY_1 + ",2:" + KEY_1, 1);
        String stored = sameKeyTwice.encrypt(PLAINTEXT, NATIONAL_ID);

        assertThatExceptionOfType(FieldDecryptionException.class)
                .isThrownBy(() -> sameKeyTwice.decrypt("v2:" + stored.substring(3), NATIONAL_ID));
    }

    @Test
    void aTamperedValueIsNotDecrypted() {
        String stored = cipher.encrypt(PLAINTEXT, NATIONAL_ID);
        byte[] bytes = Base64.getDecoder().decode(stored.substring(3));
        bytes[bytes.length - 1] ^= 1;
        String tampered = "v1:" + Base64.getEncoder().encodeToString(bytes);

        assertThatExceptionOfType(FieldDecryptionException.class)
                .isThrownBy(() -> cipher.decrypt(tampered, NATIONAL_ID));
    }

    @Test
    void afterARotationOldValuesAreStillReadAndNewOnesUseTheNewKey() {
        String old = cipher.encrypt(PLAINTEXT, NATIONAL_ID);
        FieldCipher rotated = cipher("1:" + KEY_1 + ",2:" + KEY_2, 2);

        assertThat(rotated.decrypt(old, NATIONAL_ID)).isEqualTo(PLAINTEXT);
        String renewed = rotated.encrypt(PLAINTEXT, NATIONAL_ID);
        assertThat(renewed).startsWith("v2:");
        assertThat(rotated.decrypt(renewed, NATIONAL_ID)).isEqualTo(PLAINTEXT);
        // The old cipher does not have key 2.
        assertThatExceptionOfType(FieldDecryptionException.class)
                .isThrownBy(() -> cipher.decrypt(renewed, NATIONAL_ID));
    }

    @Test
    void aValueEncryptedWithAnotherKeyIsNotDecrypted() {
        String stored = cipher("1:" + KEY_2, 1).encrypt(PLAINTEXT, NATIONAL_ID);

        assertThatExceptionOfType(FieldDecryptionException.class).isThrownBy(() -> cipher.decrypt(stored, NATIONAL_ID));
    }

    /** Whatever is in the column: a value stored in clear by mistake must not come back in the error. */
    @Test
    void errorsNeverRepeatTheStoredValueNorThePlaintext() {
        String stored = cipher.encrypt(PLAINTEXT, NATIONAL_ID);
        String body = stored.substring(3);
        for (String broken : new String[] {
            PLAINTEXT, "v1:" + PLAINTEXT, "v9:" + body, "vx:" + body, "v1:", "v1:not base64 !", "v1:AAAA", ""
        }) {
            assertThatExceptionOfType(FieldDecryptionException.class)
                    .as(broken)
                    .isThrownBy(() -> cipher.decrypt(broken, NATIONAL_ID))
                    .satisfies(error -> {
                        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                            assertThat(String.valueOf(cause.getMessage())).doesNotContain(PLAINTEXT);
                            assertThat(cause.toString()).doesNotContain(PLAINTEXT);
                            if (!body.isEmpty()) {
                                assertThat(String.valueOf(cause.getMessage())).doesNotContain(body);
                            }
                        }
                        assertThat(error).hasMessageContaining("patient.national_id");
                    });
        }
    }

    @Test
    void theContextRejectsAnythingButTableDotColumn() {
        for (String column : new String[] {"national_id", "patient.", "Patient.national_id", "a.b.c", "a b.c", ""}) {
            assertThatExceptionOfType(IllegalArgumentException.class)
                    .as(column)
                    .isThrownBy(() -> new EncryptionContext(CLINIC_A, column));
        }
        assertThatExceptionOfType(NullPointerException.class)
                .isThrownBy(() -> new EncryptionContext(null, "patient.national_id"));
    }

    @Test
    void neverPrintsItsKeys() {
        assertThat(cipher.toString()).doesNotContain(KEY_1);
    }

    private static FieldCipher cipher(String fieldKeys, int active) {
        return new FieldCipher(new CryptoProperties(fieldKeys, active, INDEX_KEY));
    }
}
