package es.crisbr.dentasoft.patients.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * The active clinic's changes of patient status: Hibernate and Row Level Security only ever show its own. Changes are
 * only inserted.
 */
public interface PatientStatusChangeRepository extends JpaRepository<PatientStatusChange, UUID> {

    /** Every change of the patient's status, oldest first. */
    List<PatientStatusChange> findByPatientIdOrderByPatientVersion(UUID patientId);

    /** The last change of the patient's status, if any: the current deactivation of a deactivated patient. */
    Optional<PatientStatusChange> findFirstByPatientIdOrderByPatientVersionDesc(UUID patientId);
}
