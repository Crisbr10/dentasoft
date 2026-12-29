package app.dentasoft.patients.internal;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedListRead;
import app.dentasoft.patients.PatientAppointments;
import app.dentasoft.patients.PatientAppointments.PendingAppointments;
import app.dentasoft.patients.internal.PatientAppointmentsException.Problem;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.shared.PageLimits;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The patients who were deactivated before that cancelled their appointments, and still have some to come (M04-T10, ADR
 * 0043). An {@code ADMIN_CLINICA}, the only role that sees deactivated patients, resolves them one by one: reactivates
 * the patient, or cancels the appointments here. Nothing cancels them by itself.
 *
 * <p>A blocked patient (M04-T08) is in none of this: neither they nor their appointments are found.
 */
@Service
@PreAuthorize("hasRole('ADMIN_CLINICA')")
public class DeactivatedPatientsAppointments {

    private final PatientRepository patients;
    private final PatientAppointments appointments;

    DeactivatedPatientsAppointments(PatientRepository patients, PatientAppointments appointments) {
        this.patients = patients;
        this.appointments = appointments;
    }

    /** How many there are, and nothing about any of them: that is why it is not audited as a read of patients. */
    @Transactional(readOnly = true)
    public long count() {
        return patients.countDeactivatedAmong(ids(appointments.upcomingByPatient()));
    }

    /** One page of them, each with how many appointments they have to come. */
    @AuditedListRead(AuditEntityType.PATIENT)
    @Transactional(readOnly = true)
    public Page<DeactivatedPatientSummary> list(Pageable pageable) {
        Pageable requested = PageLimits.bounded(pageable, PatientRepository.SORTABLE);
        // The id last: names repeat, and rows that tie have no fixed order, so pages could overlap.
        Pageable bounded = PageRequest.of(
                requested.getPageNumber(),
                requested.getPageSize(),
                requested.getSort().and(Sort.by("id")));
        Map<UUID, Long> upcoming = appointments.upcomingByPatient();
        return patients.findDeactivatedAmong(ids(upcoming), bounded)
                .map(patient -> DeactivatedPatientSummary.of(patient, upcoming.getOrDefault(patient.getId(), 0L)));
    }

    /**
     * Cancels the appointments to come of a deactivated patient, all in one transaction, as their deactivation would
     * have done. The ones under way or that nobody closed stay as they are. The locks are taken in the same order as
     * {@link Patients#deactivate}: the agenda, the patient and the appointments. A reactivation waits for the patient's.
     *
     * @param seen the appointments to come that the user was warned of: exactly the ones there are, or nothing changes
     * @throws PatientAppointmentsException if they are not the ones in {@code seen}
     * @throws PatientNotFoundException if the active clinic has no patient with {@code id}
     * @throws PatientStatusConflictException if the patient is in use: theirs are cancelled in the agenda
     */
    @Transactional
    public void cancel(UUID id, Set<SeenAppointment> seen) {
        appointments.lockAgendaOf(id);
        Patient patient = patients.findByIdForUpdate(id).orElseThrow(PatientNotFoundException::new);
        if (!patient.isDeleted()) {
            throw new PatientStatusConflictException(false);
        }
        // Read again: while this waited for the locks, the agenda may have changed.
        PendingAppointments pending = appointments.pendingOf(id);
        if (!SeenAppointment.of(pending.upcoming()).equals(seen) || !appointments.cancel(pending.upcoming())) {
            throw new PatientAppointmentsException(Problem.CHANGED);
        }
    }

    private static UUID[] ids(Map<UUID, Long> upcoming) {
        return upcoming.keySet().toArray(UUID[]::new);
    }

    /** Enough to recognise the patient, as in a search, and how many appointments they have to come. */
    public record DeactivatedPatientSummary(
            UUID id, long recordNumber, String givenName, String familyName, long upcomingAppointments) {

        static DeactivatedPatientSummary of(Patient patient, long upcomingAppointments) {
            return new DeactivatedPatientSummary(
                    patient.getId(),
                    patient.getRecordNumber(),
                    patient.getGivenName(),
                    patient.getFamilyName(),
                    upcomingAppointments);
        }

        /** Never prints personal data. */
        @Override
        public String toString() {
            return "DeactivatedPatientSummary[id=" + id + "]";
        }
    }
}
