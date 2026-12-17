package app.dentasoft.scheduling.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** The statuses of the active clinic's appointments: insert and read only (V028). */
public interface AppointmentStatusChangeRepository extends JpaRepository<AppointmentStatusChange, UUID> {

    /** Every status the appointment has had, oldest first. */
    List<AppointmentStatusChange> findAllByAppointmentIdOrderByCreatedAtAscIdAsc(UUID appointmentId);

    /** The statuses of several appointments, oldest first. */
    List<AppointmentStatusChange> findAllByAppointmentIdInOrderByCreatedAtAscIdAsc(Collection<UUID> appointmentIds);
}
