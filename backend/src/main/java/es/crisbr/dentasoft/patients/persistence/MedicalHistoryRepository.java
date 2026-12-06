package es.crisbr.dentasoft.patients.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Medical histories of the active clinic's patients: Hibernate and Row Level Security only ever show its own. */
public interface MedicalHistoryRepository extends JpaRepository<MedicalHistory, UUID> {

    /** The patient's history in use, if they have one. */
    Optional<MedicalHistory> findByPatientIdAndDeletedAtIsNull(UUID patientId);

    /** The patient's history, withdrawn or not: a patient has one at most (V016). */
    Optional<MedicalHistory> findByPatientId(UUID patientId);
}
