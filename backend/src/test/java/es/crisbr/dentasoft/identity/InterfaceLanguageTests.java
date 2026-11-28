package es.crisbr.dentasoft.identity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** The language a clinic's locale gives when the user has not chosen one (M02-T10). */
class InterfaceLanguageTests {

    @ParameterizedTest
    @ValueSource(strings = {"es-ES", "es", "es-MX", "ES-es"})
    void aSpanishLocaleGivesSpanish(String locale) {
        assertThat(InterfaceLanguage.ofLocale(locale)).contains(InterfaceLanguage.ES);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"en-GB", "ca-ES", " ", "not a locale"})
    void anyOtherLocaleGivesNone(String locale) {
        assertThat(InterfaceLanguage.ofLocale(locale)).isEmpty();
    }

    @Test
    void onlySpanishIsAvailableForNow() {
        assertThat(InterfaceLanguage.values()).containsExactly(InterfaceLanguage.ES);
    }
}
