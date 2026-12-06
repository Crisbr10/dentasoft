package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.internal.ClinicalRecords.MedicalHistoryData;
import es.crisbr.dentasoft.shared.NoControlCharacters;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * The whole new medical history of a patient. Text is stripped, and blank text becomes {@code null}; line breaks are
 * kept.
 *
 * @param conditions past and present conditions («antecedentes»)
 * @param notes anything else the practitioner should know («observaciones»)
 * @param version missing to record the first one; the version the client read to replace it, refused with 409 if it is
 *     no longer current
 */
public record MedicalHistoryRequest(
        @Nullable @NoControlCharacters(allowLineBreaks = true) @Size(max = MedicalHistoryRequest.MAX_TEXT)
        String conditions,

        @Nullable @NoControlCharacters(allowLineBreaks = true) @Size(max = MedicalHistoryRequest.MAX_TEXT)
        String medications,

        @Nullable @NoControlCharacters(allowLineBreaks = true) @Size(max = MedicalHistoryRequest.MAX_TEXT)
        String notes,

        @Nullable @PositiveOrZero Long version) {

    static final int MAX_TEXT = 4000;

    public MedicalHistoryRequest {
        conditions = PatientRequest.clean(conditions);
        medications = PatientRequest.clean(medications);
        notes = PatientRequest.clean(notes);
    }

    MedicalHistoryData toData() {
        return new MedicalHistoryData(conditions, medications, notes);
    }

    /** Never prints clinical data, should a request end up in a log. */
    @Override
    public String toString() {
        return "MedicalHistoryRequest[version=" + version + "]";
    }
}
