package app.dentasoft.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What a PDF request accepts (M05-T04, ADR 0035). */
class PdfRequestTests {

    private static final PdfMetadata METADATA = new PdfMetadata("example.title", "Clínica Dental Ejemplo");

    @ParameterizedTest
    @ValueSource(strings = {"", "../outside", "test/../example", "/example", "example.html", "Example", "a//b", "a b"})
    void theTemplateIsAPlainNameOfTheFolder(String template) {
        assertThatThrownBy(() -> new PdfRequest(template, Locale.ROOT, Map.of(), METADATA))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theLogoVariableIsReservedForTheGenerator() {
        assertThatThrownBy(
                        () -> new PdfRequest("example", Locale.ROOT, Map.of(PdfRequest.LOGO_VARIABLE, true), METADATA))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theRequestKeepsItsOwnCopies() {
        Map<String, Object> variables = new HashMap<>(Map.of("name", "Ana"));
        byte[] logo = {1, 2, 3};
        PdfRequest request = new PdfRequest("consents/treatment", Locale.ROOT, variables, METADATA, logo);

        variables.put("name", "Otra");
        logo[0] = 9;
        request.logo()[1] = 9;

        assertThat(request.variables()).containsEntry("name", "Ana");
        assertThat(request.logo()).containsExactly(1, 2, 3);
        assertThat(request.toString()).doesNotContain("Ana");
    }

    @Test
    void anEmptyLogoIsRefused() {
        assertThatThrownBy(() -> new PdfRequest("example", Locale.ROOT, Map.of(), METADATA, new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Title", "a..b", "a b", "../x"})
    void theTitleIsAKeyOfTheMessages(String key) {
        assertThatThrownBy(() -> new PdfMetadata(key, "Clínica")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theAuthorIsAShortClinicNameWithoutControlCharacters() {
        assertThatThrownBy(() -> new PdfMetadata("example.title", " ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PdfMetadata("example.title", "Clínica\nOtra"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PdfMetadata("example.title", "x".repeat(201)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
