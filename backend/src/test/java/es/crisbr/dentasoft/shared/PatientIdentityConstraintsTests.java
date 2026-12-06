package es.crisbr.dentasoft.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link SpanishPersonalId} and {@link PhoneNumber}: the documents and telephones a patient may have. */
class PatientIdentityConstraintsTests {

    private final SpanishPersonalId.Validator documents = new SpanishPersonalId.Validator();
    private final PhoneNumber.Validator phones = new PhoneNumber.Validator();

    /** Invented: small numbers with their check letters. */
    @ParameterizedTest
    @ValueSource(strings = {"00000000T", "00000023T", "X0000000T", "Y0000000Z", "Z0000000M"})
    void dnisAndNiesWithTheirCheckLetterAreValid(String document) {
        assertThat(documents.isValid(document, null)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"00000000A", "X0000000A", "B12345674", "A58818501", "K0000000J", "0000000T", "x0000000t", ""})
    void wrongLettersCifsAndOtherFormatsAreNot(String document) {
        assertThat(documents.isValid(document, null)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "612345678",
                "612 34 56 78",
                "+34 612 34 56 78",
                "0034612345678",
                "(+34) 612.34.56.78",
                "+44 20 7946 0000",
                "91-123-45-67"
            })
    void telephonesAsPeopleWriteThemAreValid(String phone) {
        assertThat(phones.isValid(phone, null)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "61234567",
                "+34 612 34 56 78 90 12 34",
                "612345678901234567",
                "6123456789-",
                "++34612345678",
                "612 abc 678",
                "612345678 ext 2",
                " 612345678",
                "+"
            })
    void anythingElseIsNot(String phone) {
        assertThat(phones.isValid(phone, null)).isFalse();
    }
}
