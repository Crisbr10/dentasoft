package app.dentasoft.patients.internal;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntityId;
import app.dentasoft.audit.AuditedRead;
import app.dentasoft.patients.LastCareSource;
import app.dentasoft.patients.PatientAttendances;
import app.dentasoft.patients.persistence.AllergyVersionRepository;
import app.dentasoft.patients.persistence.MedicalHistoryVersionRepository;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.tenancy.ClinicDirectory;
import app.dentasoft.tenancy.ClinicRetention;
import app.dentasoft.tenancy.TenantContext;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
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
 * <p>The last care is the latest of the patient's last attended appointment ({@link PatientAttendances}), their last
 * clinical change (medical history or allergies) and their admission. The law counts from the discharge of each care process, which is never before its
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
    private final List<PatientAttendances> attendances;
    private final ClinicRetention retention;
    private final ClinicDirectory clinics;

    PatientRetentions(
            PatientRepository patients,
            MedicalHistoryVersionRepository medicalHistoryVersions,
            AllergyVersionRepository allergyVersions,
            List<PatientAttendances> attendances,
            ClinicRetention retention,
            ClinicDirectory clinics) {
        this.patients = patients;
        this.medicalHistoryVersions = medicalHistoryVersions;
        this.allergyVersions = allergyVersions;
        this.attendances = attendances;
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
        Instant lastCare = patient.getCreatedAt();
        LastCareSource source = LastCareSource.PATIENT_CREATED;
        // A clinical change at the very instant of the admission still counts as clinical.
        if (lastClinicalChange.isPresent() && !lastClinicalChange.get().isBefore(lastCare)) {
            lastCare = lastClinicalChange.get();
            source = LastCareSource.CLINICAL_RECORD;
        }
        Optional<Instant> lastAttendance = attendances.stream()
                .map(attendance -> attendance.lastOf(id))
                .flatMap(Optional::stream)
                .max(Instant::compareTo);
        if (lastAttendance.isPresent() && lastAttendance.get().isAfter(lastCare)) {
            lastCare = lastAttendance.get();
            source = LastCareSource.APPOINTMENT_ATTENDED;
        }
        LocalDate lastCareDate = lastCare.atZone(zone()).toLocalDate();
        int years = retention.effectiveYears();
        return new PatientRetentionDetails(lastCareDate, source, years, lastCareDate.plusYears(years));
    }

    /** The active clinic's time zone, in which retention periods are counted. */
    public ZoneId zone() {
        return clinics.timeZone(TenantContext.current()).orElse(DEFAULT_ZONE);
    }

    /** Today in the active clinic: a retention period has expired once its {@code eligibleFrom} is not after it. */
    public LocalDate today() {
        return LocalDate.now(zone());
    }

    /** The years of the active clinic's retention period that apply. */
    public int effectiveYears() {
        return retention.effectiveYears();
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
