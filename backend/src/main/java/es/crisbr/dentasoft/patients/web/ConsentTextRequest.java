package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.shared.NoControlCharacters;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * A new version of the clinic's legal text for a consent purpose. The body is stripped; its line breaks are kept.
 *
 * @param language ISO 639-1 code in lower case, such as {@code es}
 */
public record ConsentTextRequest(
        @NotNull ContactPurpose purpose,

        @NotNull @Pattern(regexp = "[a-z]{2}") String language,

        @NotBlank @NoControlCharacters(allowLineBreaks = true) @Size(max = ConsentTextRequest.MAX_BODY)
        String body) {

    /** As the database's {@code consent_text_body_check} (V020). */
    static final int MAX_BODY = 20000;

    public ConsentTextRequest {
        body = body == null ? null : body.strip();
    }
}
