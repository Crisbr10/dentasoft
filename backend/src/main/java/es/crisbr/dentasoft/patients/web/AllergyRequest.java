package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.AllergySeverity;
import es.crisbr.dentasoft.patients.internal.ClinicalRecords.AllergyData;
import es.crisbr.dentasoft.shared.NoControlCharacters;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * A new allergy of a patient. Text is stripped, and blank notes become {@code null}.
 *
 * @param substance what the patient is allergic to; it never changes afterwards
 * @param severity {@code UNKNOWN} if missing: it is then shown as an alert, like a severe one
 * @param notes the reaction and anything else worth knowing; line breaks are kept
 */
public record AllergyRequest(
        @NotBlank @NoControlCharacters @Size(max = AllergyRequest.MAX_SUBSTANCE)
        String substance,

        @Nullable AllergySeverity severity,

        @Nullable @NoControlCharacters(allowLineBreaks = true) @Size(max = AllergyRequest.MAX_NOTES)
        String notes) {

    static final int MAX_SUBSTANCE = 200;

    static final int MAX_NOTES = 2000;

    public AllergyRequest {
        substance = substance == null ? null : substance.strip();
        notes = PatientRequest.clean(notes);
    }

    AllergyData toData() {
        return new AllergyData(substance, severity == null ? AllergySeverity.UNKNOWN : severity, notes);
    }

    /** Never prints clinical data, should a request end up in a log. */
    @Override
    public String toString() {
        return "AllergyRequest[severity=" + severity + "]";
    }
}
