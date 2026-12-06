package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.internal.Patients.PatientSearch;
import es.crisbr.dentasoft.patients.persistence.NationalIds;
import es.crisbr.dentasoft.shared.NoControlCharacters;
import es.crisbr.dentasoft.shared.PhoneNumber;
import es.crisbr.dentasoft.shared.SpanishPersonalId;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * What to search the active clinic's patients by. It travels in the body of a {@code POST}, never in the URL: names,
 * telephones and documents are personal data, and a URL ends up in proxy logs and browser histories. Every criterion
 * given must match; with none, the search lists every patient in use.
 *
 * @param name words that must all appear in the patient's names, in any case and with or without accents
 * @param phone the telephone, with or without the Spanish prefix and with any spaces or separators
 * @param recordNumber the record number («número de historia»)
 * @param nationalId the DNI or NIE, found by exact equality
 */
public record PatientSearchRequest(
        @Nullable @NoControlCharacters @Size(max = 100) String name,
        @Nullable @PhoneNumber String phone,
        @Nullable @Positive Long recordNumber,
        @Nullable @SpanishPersonalId String nationalId) {

    public PatientSearchRequest {
        name = PatientRequest.clean(name);
        phone = PatientRequest.clean(phone);
        nationalId = NationalIds.normalizeOrNull(nationalId);
    }

    PatientSearch toSearch() {
        return new PatientSearch(name, phone, recordNumber, nationalId);
    }

    /** Never prints the terms, which are personal data. */
    @Override
    public String toString() {
        return "PatientSearchRequest[" + toSearch() + "]";
    }
}
