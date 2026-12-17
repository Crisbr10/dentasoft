package app.dentasoft.scheduling.web;

import app.dentasoft.shared.NoControlCharacters;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * Marks the appointment as a special case, so it may overlap others of its practitioner, never of its room. Missing for
 * an ordinary appointment.
 *
 * @param reason why, always required; line breaks are kept
 */
public record SpecialCaseRequest(
        @NotBlank @NoControlCharacters(allowLineBreaks = true) @Size(max = 500)
        String reason) {

    public SpecialCaseRequest {
        reason = reason == null ? null : reason.strip();
    }

    static @Nullable String reasonOf(@Nullable SpecialCaseRequest request) {
        return request == null ? null : request.reason();
    }

    /** Never prints the reason. */
    @Override
    public String toString() {
        return "SpecialCaseRequest[]";
    }
}
