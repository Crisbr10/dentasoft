package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.AllergySeverity;
import es.crisbr.dentasoft.patients.internal.ClinicalRecords.AllergyChange;
import es.crisbr.dentasoft.shared.NoControlCharacters;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * The new severity and notes of an allergy, with the same rules as {@link AllergyRequest}. The substance never changes:
 * one recorded by mistake is withdrawn as {@code ENTERED_IN_ERROR} and recorded again.
 *
 * @param substance must be missing: a request that tries to change the substance is refused, never half applied
 * @param severity required here: a change states it explicitly
 * @param version the version of the allergy the client read; the change is refused with 409 if it is no longer current
 */
public record UpdateAllergyRequest(
        @Null(message = "{es.crisbr.dentasoft.patients.AllergySubstance.fixed}") @Nullable
        String substance,

        @NotNull AllergySeverity severity,

        @Nullable @NoControlCharacters(allowLineBreaks = true) @Size(max = AllergyRequest.MAX_NOTES)
        String notes,

        @NotNull @PositiveOrZero Long version) {

    public UpdateAllergyRequest {
        notes = PatientRequest.clean(notes);
    }

    AllergyChange toChange() {
        return new AllergyChange(severity, notes);
    }

    /** Never prints clinical data, should a request end up in a log. */
    @Override
    public String toString() {
        return "UpdateAllergyRequest[severity=" + severity + ", version=" + version + "]";
    }
}
