package app.dentasoft.scheduling.internal;

import app.dentasoft.patients.PatientDataExportSection;
import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.VisitType;
import app.dentasoft.scheduling.persistence.Appointment;
import app.dentasoft.scheduling.persistence.AppointmentRepository;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * The patient's appointments in their data export (ADR 0029): every one, whatever its status, with its reason and notes
 * decrypted.
 */
@Component
@Order(900)
class AppointmentsExportSection implements PatientDataExportSection {

    private final AppointmentRepository appointments;

    AppointmentsExportSection(AppointmentRepository appointments) {
        this.appointments = appointments;
    }

    @Override
    public String name() {
        return "appointments";
    }

    @Override
    public Set<String> tables() {
        return Set.of("appointment");
    }

    @Override
    public List<ExportedAppointment> content(UUID patientId) {
        return appointments.findAllByPatientIdOrderByStartsAtAscIdAsc(patientId).stream()
                .map(ExportedAppointment::of)
                .toList();
    }

    /** An appointment of the patient, cancelled and missed ones included. */
    record ExportedAppointment(
            UUID id,
            Instant startsAt,
            Instant endsAt,
            AppointmentStatus status,
            VisitType visitType,
            @Nullable String reason,
            @Nullable String notes,
            UUID practitionerRoleId,
            UUID locationId,
            Instant createdAt,
            @Nullable UUID createdBy,
            Instant updatedAt) {

        static ExportedAppointment of(Appointment appointment) {
            return new ExportedAppointment(
                    appointment.getId(),
                    appointment.getStartsAt(),
                    appointment.getEndsAt(),
                    appointment.getStatus(),
                    appointment.getVisitType(),
                    appointment.getReason(),
                    appointment.getNotes(),
                    appointment.getPractitionerRoleId(),
                    appointment.getLocationId(),
                    appointment.getCreatedAt(),
                    appointment.getCreatedBy(),
                    appointment.getUpdatedAt());
        }

        /** Never prints the reason nor the notes: clinical data. */
        @Override
        public String toString() {
            return "ExportedAppointment[id=" + id + "]";
        }
    }
}
