package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.PatientStatusFilter;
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
 * @param phone the telephone, with any spaces or separators: «612 345 678», «+34 612 345 678» and «0034 612 345 678»
 *     find the same patient. The prefix is recognised only with {@code +} or {@code 00} in front: «34612345678» is
 *     another number
 * @param recordNumber the record number («número de historia»)
 * @param nationalId the DNI or NIE, found by exact equality
 * @param status which patients by their status: {@code ACTIVE} if missing. Only {@code ADMIN_CLINICA} asks for {@code
 *     DEACTIVATED} or {@code ALL}; anyone else gets a 403
 */
public record PatientSearchRequest(
        @Nullable @NoControlCharacters @Size(max = 100) String name,
        @Nullable @PhoneNumber String phone,
        @Nullable @Positive Long recordNumber,
        @Nullable @SpanishPersonalId String nationalId,
        @Nullable PatientStatusFilter status) {

    public PatientSearchRequest {
        name = PatientRequest.clean(name);
        phone = PatientRequest.clean(phone);
        nationalId = NationalIds.normalizeOrNull(nationalId);
    }

    PatientSearch toSearch() {
        return new PatientSearch(name, phone, recordNumber, nationalId, status);
    }

    /** Never prints the terms, which are personal data. */
    @Override
    public String toString() {
        return "PatientSearchRequest[" + toSearch() + "]";
    }
}
