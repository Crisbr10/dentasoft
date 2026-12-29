package app.dentasoft.scheduling.internal;

import app.dentasoft.patients.PatientDataExportSection;
import app.dentasoft.scheduling.AppointmentDetails.SpecialCase;
import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.CancellationOrigin;
import app.dentasoft.scheduling.VisitType;
import app.dentasoft.scheduling.persistence.Appointment;
import app.dentasoft.scheduling.persistence.AppointmentRepository;
import app.dentasoft.scheduling.persistence.AppointmentStatusChange;
import app.dentasoft.scheduling.persistence.AppointmentStatusChangeRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * The patient's appointments in their data export (ADR 0029): every one, whatever its status, with its texts decrypted
 * and every status it has had.
 */
@Component
@Order(900)
class AppointmentsExportSection implements PatientDataExportSection {

    private final AppointmentRepository appointments;
    private final AppointmentStatusChangeRepository history;

    AppointmentsExportSection(AppointmentRepository appointments, AppointmentStatusChangeRepository history) {
        this.appointments = appointments;
        this.history = history;
    }

    @Override
    public String name() {
        return "appointments";
    }

    @Override
    public Set<String> tables() {
        return Set.of("appointment", "appointment_status_history");
    }

    @Override
    public List<ExportedAppointment> content(UUID patientId) {
        return exported(appointments.findAllByPatientIdOrderByStartsAtAscIdAsc(patientId));
    }

    /** The appointments of a blocked patient are hidden from the entity: the legal export reads them natively. */
    @Override
    public List<ExportedAppointment> contentOfBlocked(UUID patientId) {
        return exported(appointments.findAllOfBlockedPatient(patientId));
    }

    private List<ExportedAppointment> exported(List<Appointment> ofPatient) {
        Map<UUID, List<ExportedStatus>> statuses = history
                .findAllByAppointmentIdInOrderByCreatedAtAscIdAsc(
                        ofPatient.stream().map(Appointment::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(
                        AppointmentStatusChange::getAppointmentId,
                        Collectors.mapping(ExportedStatus::of, Collectors.toList())));
        return ofPatient.stream()
                .map(appointment ->
                        ExportedAppointment.of(appointment, statuses.getOrDefault(appointment.getId(), List.of())))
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
            @Nullable UUID locationId,
            @Nullable SpecialCase specialCase,
            List<ExportedStatus> statusHistory,
            Instant createdAt,
            @Nullable UUID createdBy,
            Instant updatedAt) {

        static ExportedAppointment of(Appointment appointment, List<ExportedStatus> statusHistory) {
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
                    Appointments.specialCase(appointment),
                    statusHistory,
                    appointment.getCreatedAt(),
                    appointment.getCreatedBy(),
                    appointment.getUpdatedAt());
        }

        /** Never prints the reasons nor the notes: clinical data. */
        @Override
        public String toString() {
            return "ExportedAppointment[id=" + id + "]";
        }
    }

    /**
     * A status the appointment was given; {@code fromStatus} is {@code null} when it was created, and {@code
     * cancellationOrigin} unless it is a cancellation whose origin was stored (V034).
     */
    record ExportedStatus(
            @Nullable AppointmentStatus fromStatus,
            AppointmentStatus toStatus,
            Instant changedAt,
            @Nullable UUID changedBy,
            @Nullable CancellationOrigin cancellationOrigin) {

        static ExportedStatus of(AppointmentStatusChange change) {
            return new ExportedStatus(
                    change.getFromStatus(),
                    change.getToStatus(),
                    change.getCreatedAt(),
                    change.getCreatedBy(),
                    change.getCancellationOrigin());
        }
    }
}
