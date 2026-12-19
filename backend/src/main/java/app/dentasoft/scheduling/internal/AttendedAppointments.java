package app.dentasoft.scheduling.internal;

import app.dentasoft.patients.PatientAttendances;
import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.persistence.AppointmentRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The last appointment a patient attended, for their retention period (M06-T02, ADR 0029 and ADR 0038). */
@Component
class AttendedAppointments implements PatientAttendances {

    /** One that nobody closed was attended too: leaving it out would put the date earlier than it is. */
    private static final Set<AppointmentStatus> ATTENDED =
            Set.of(AppointmentStatus.IN_PROGRESS, AppointmentStatus.FULFILLED);

    private final AppointmentRepository appointments;

    AttendedAppointments(AppointmentRepository appointments) {
        this.appointments = appointments;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Instant> lastOf(UUID patientId) {
        return appointments.findLastStartOfPatient(patientId, ATTENDED);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasUpcoming(UUID patientId) {
        return appointments.existsUpcomingOfPatient(patientId, Instant.now());
    }
}
