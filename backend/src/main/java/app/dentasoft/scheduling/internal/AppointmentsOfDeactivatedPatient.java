package app.dentasoft.scheduling.internal;

import app.dentasoft.patients.PatientAppointments;
import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.persistence.AppointmentRepository;
import app.dentasoft.scheduling.persistence.AppointmentRepository.OpenAppointment;
import app.dentasoft.scheduling.persistence.AppointmentRepository.PatientCount;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What the deactivation of a patient finds, and cancels, in the agenda (M04-T10, ADR 0043). */
@Component
class AppointmentsOfDeactivatedPatient implements PatientAppointments {

    private static final Set<AppointmentStatus> UNDER_WAY =
            Set.of(AppointmentStatus.ARRIVED, AppointmentStatus.IN_PROGRESS);

    private final AppointmentRepository appointments;
    private final AgendaLocks locks;
    private final AppointmentWriter writer;

    AppointmentsOfDeactivatedPatient(AppointmentRepository appointments, AgendaLocks locks, AppointmentWriter writer) {
        this.appointments = appointments;
        this.locks = locks;
        this.writer = writer;
    }

    @Override
    @Transactional(readOnly = true)
    public PendingAppointments pendingOf(UUID patientId) {
        Instant now = Instant.now();
        List<PendingAppointment> upcoming = new ArrayList<>();
        List<PendingAppointment> underWay = new ArrayList<>();
        List<PendingAppointment> unclosed = new ArrayList<>();
        for (OpenAppointment open : appointments.findOpenOfPatient(patientId)) {
            List<PendingAppointment> kind =
                    UNDER_WAY.contains(open.status()) ? underWay : isUpcoming(open, now) ? upcoming : unclosed;
            kind.add(new PendingAppointment(open.id(), open.version(), open.startsAt(), open.endsAt()));
        }
        return new PendingAppointments(upcoming, underWay, unclosed);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Long> upcomingByPatient() {
        Instant now = Instant.now();
        return appointments.countUpcomingByPatient(now.minus(Slot.LONGEST), now).stream()
                .collect(Collectors.toMap(PatientCount::getPatientId, PatientCount::getTotal));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockAgendaOf(UUID patientId) {
        Instant now = Instant.now();
        List<OpenAppointment> upcoming = appointments.findOpenOfPatient(patientId).stream()
                .filter(open -> !UNDER_WAY.contains(open.status()) && isUpcoming(open, now))
                .toList();
        locks.lock(
                upcoming.stream().map(OpenAppointment::practitionerRoleId).toList(),
                upcoming.stream()
                        .map(OpenAppointment::locationId)
                        .filter(Objects::nonNull)
                        .toList());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean cancel(Collection<PendingAppointment> upcoming) {
        try {
            for (PendingAppointment appointment : upcoming) {
                writer.cancelForDeactivation(appointment.id(), appointment.version());
            }
            return true;
        } catch (AppointmentException changed) {
            // A change of status locks no agenda: one may have come between the read and this.
            if (changed.problem() == AppointmentProblem.VERSION_CONFLICT) {
                return false;
            }
            throw changed;
        }
    }

    private static boolean isUpcoming(OpenAppointment open, Instant now) {
        return open.endsAt().isAfter(now);
    }
}
