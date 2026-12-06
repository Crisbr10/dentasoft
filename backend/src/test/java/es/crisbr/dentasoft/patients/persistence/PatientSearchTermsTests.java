package es.crisbr.dentasoft.patients.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** How names and telephones are normalized for searching (V017). */
class PatientSearchTermsTests {

    @Test
    void namesLoseCaseAccentsAndExtraSpaces() {
        assertThat(PatientSearchTerms.name("  María José ", "NÚÑEZ   Güell-Àvila"))
                .isEqualTo("maria jose nunez guell-avila");
        assertThat(PatientSearchTerms.words("İlkay Çelik")).isEqualTo("ilkay celik");
    }

    @Test
    void wordsOfABlankTextAreNone() {
        assertThat(PatientSearchTerms.wordsOf("   ")).isEmpty();
        assertThat(PatientSearchTerms.wordsOf(" Ána  pérez ")).containsExactly("ana", "perez");
    }

    @ParameterizedTest
    @CsvSource({
        "612 34 56 78, 612345678",
        "+34 612 34 56 78, 612345678",
        "0034 612-34-56-78, 612345678",
        "(+34) 612.34.56.78, 612345678",
        "+44 20 7946 0000, 442079460000",
        "0044 20 7946 0000, 442079460000",
        // Not a Spanish number with its prefix: 34 followed by ten digits is another number.
        "+34 6123456789, 346123456789"
    })
    void telephonesKeepDigitsWithoutTheSpanishPrefix(String phone, String normalized) {
        assertThat(PatientSearchTerms.phone(phone)).isEqualTo(normalized);
    }

    @Test
    void aTelephoneWithoutDigitsIsNone() {
        assertThat(PatientSearchTerms.phone(null)).isNull();
        assertThat(PatientSearchTerms.phone(" - ")).isNull();
    }

    @Test
    void likeWildcardsAreEscaped() {
        assertThat(PatientSearchTerms.escapeLike("50%_a\\b")).isEqualTo("50\\%\\_a\\\\b");
    }
}
