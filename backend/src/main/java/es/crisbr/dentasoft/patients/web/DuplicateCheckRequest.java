package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.internal.Patients.DuplicateQuery;
import es.crisbr.dentasoft.patients.persistence.NationalIds;
import es.crisbr.dentasoft.shared.NoControlCharacters;
import es.crisbr.dentasoft.shared.PersonNames;
import es.crisbr.dentasoft.shared.SpanishPersonalId;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * A patient about to be admitted, to warn about possible duplicates in the active clinic before saving it: the same
 * document, or the same names and date of birth. In the body of a {@code POST}, like a search.
 */
public record DuplicateCheckRequest(
        @NotBlank
        @NoControlCharacters
        @Pattern(regexp = PersonNames.PATTERN, message = PersonNames.MESSAGE)
        @Size(max = 100)
        String givenName,

        @NotBlank
        @NoControlCharacters
        @Pattern(regexp = PersonNames.PATTERN, message = PersonNames.MESSAGE)
        @Size(max = 150)
        String familyName,

        @Nullable LocalDate birthDate,
        @Nullable @SpanishPersonalId String nationalId) {

    public DuplicateCheckRequest {
        givenName = givenName == null ? null : givenName.strip();
        familyName = familyName == null ? null : familyName.strip();
        nationalId = NationalIds.normalizeOrNull(nationalId);
    }

    @AssertTrue(message = "{es.crisbr.dentasoft.patients.BirthDate.message}")
    boolean isBirthDatePlausible() {
        return PatientRequest.plausibleBirthDate(birthDate);
    }

    DuplicateQuery toQuery() {
        return new DuplicateQuery(givenName, familyName, birthDate, nationalId);
    }

    /** Never prints personal data. */
    @Override
    public String toString() {
        return "DuplicateCheckRequest[" + toQuery() + "]";
    }
}
