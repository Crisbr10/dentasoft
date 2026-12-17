package app.dentasoft.scheduling.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * The active clinic's appointments: Hibernate and Row Level Security only ever show its own. Appointments are never
 * deleted (V027), and this repository is audited ({@code @AuditedEntity}): no bulk updates. Write them through {@code
 * AppointmentWriter}, which turns an overlap into a 409.
 */
public interface AppointmentRepository extends JpaRepository<Appointment, UUID> {

    /** Every appointment of the patient, oldest first, whatever its status: for the patient's data export. */
    List<Appointment> findAllByPatientIdOrderByStartsAtAscIdAsc(UUID patientId);
}
