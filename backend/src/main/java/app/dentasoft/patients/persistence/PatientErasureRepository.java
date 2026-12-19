package app.dentasoft.patients.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** The active clinic's erasure records: only inserted by the application, completed by {@code destroy_patient}. */
public interface PatientErasureRepository extends JpaRepository<PatientErasure, UUID> {

    /** The record of the patient, if they were blocked. */
    Optional<PatientErasure> findByPatientId(UUID patientId);

    /** The blocked patients not yet destroyed, blocked first first. */
    List<PatientErasure> findAllByDestroyedAtIsNullOrderByBlockedAtAscIdAsc();

    /** The destroyed patients, most recent first. */
    List<PatientErasure> findAllByDestroyedAtIsNotNullOrderByDestroyedAtDescIdDesc();
}
