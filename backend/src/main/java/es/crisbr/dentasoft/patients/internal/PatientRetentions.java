package es.crisbr.dentasoft.patients.internal;

import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedEntityId;
import es.crisbr.dentasoft.audit.AuditedRead;
import es.crisbr.dentasoft.patients.LastCareSource;
import es.crisbr.dentasoft.patients.persistence.AllergyVersionRepository;
import es.crisbr.dentasoft.patients.persistence.MedicalHistoryVersionRepository;
import es.crisbr.dentasoft.patients.persistence.Patient;
import es.crisbr.dentasoft.patients.persistence.PatientRepository;
import es.crisbr.dentasoft.tenancy.ClinicDirectory;
import es.crisbr.dentasoft.tenancy.ClinicRetention;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The retention period of the active clinic's patients (M04-T05, ADR 0029): their last care and the date from which
 * their records could be deleted. Nothing is deleted nor anonymised here: that is M04-T08.
 *
 * <p>Until there is an agenda (M06), the last care is the latest of the patient's last clinical change (medical history
 * or allergies) and their admission. The law counts from the discharge of each care process, which is never before its
 * last record, so this can only put the date later, never earlier.
 *
 * <p>Only {@code ADMIN_CLINICA}, for active and deactivated patients alike. It shows dates, never clinical content.
 */
@Service
public class PatientRetentions {

    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Madrid");

    private final PatientRepository patients;
    private final MedicalHistoryVersionRepository medicalHistoryVersions;
    private final AllergyVersionRepository allergyVersions;
    private final ClinicRetention retention;
    private final ClinicDirectory clinics;

    PatientRetentions(
            PatientRepository patients,
            MedicalHistoryVersionRepository medicalHistoryVersions,
            AllergyVersionRepository allergyVersions,
            ClinicRetention retention,
            ClinicDirectory clinics) {
        this.patients = patients;
        this.medicalHistoryVersions = medicalHistoryVersions;
        this.allergyVersions = allergyVersions;
        this.retention = retention;
        this.clinics = clinics;
    }

    /** @throws PatientNotFoundException if the active clinic has no patient with {@code id}, deactivated or not */
    @AuditedRead(AuditEntityType.PATIENT_RETENTION)
    @PreAuthorize("hasRole('ADMIN_CLINICA')")
    @Transactional(readOnly = true)
    public PatientRetentionDetails get(@AuditedEntityId UUID id) {
        return of(patients.findById(id).orElseThrow(PatientNotFoundException::new));
    }

    /**
     * The retention period of a patient already read in the caller's transaction. Neither authorized nor audited: only
     * for a caller that already is, such as the patient's export ({@link PatientExports}), so both calculate it alike.
     */
    public PatientRetentionDetails of(Patient patient) {
        UUID id = patient.getId();
        Optional<Instant> lastClinicalChange = Stream.of(
                        medicalHistoryVersions.findLastChangeOfPatient(id), allergyVersions.findLastChangeOfPatient(id))
                .flatMap(Optional::stream)
                .max(Instant::compareTo);
        // A clinical change at the very instant of the admission still counts as clinical.
        boolean clinical = lastClinicalChange
                .filter(change -> !change.isBefore(patient.getCreatedAt()))
                .isPresent();
        Instant lastCare = clinical ? lastClinicalChange.orElseThrow() : patient.getCreatedAt();
        ZoneId zone = clinics.timeZone(TenantContext.current()).orElse(DEFAULT_ZONE);
        LocalDate lastCareDate = lastCare.atZone(zone).toLocalDate();
        int years = retention.effectiveYears();
        return new PatientRetentionDetails(
                lastCareDate,
                clinical ? LastCareSource.CLINICAL_RECORD : LastCareSource.PATIENT_CREATED,
                years,
                lastCareDate.plusYears(years));
    }

    /**
     * A patient's retention period.
     *
     * @param lastCareDate the day of their last care, in the clinic's time zone
     * @param lastCareSource where {@code lastCareDate} comes from
     * @param retentionYears the clinic's retention period that applies, in years
     * @param eligibleFrom the day from which their records could be deleted or anonymised: {@code lastCareDate} plus
     *     {@code retentionYears}. Nothing is deleted automatically
     */
    public record PatientRetentionDetails(
            LocalDate lastCareDate, LastCareSource lastCareSource, int retentionYears, LocalDate eligibleFrom) {

        /** Never prints the dates: the last care is the patient's. */
        @Override
        public String toString() {
            return "PatientRetentionDetails[lastCareSource=" + lastCareSource + "]";
        }
    }
}
