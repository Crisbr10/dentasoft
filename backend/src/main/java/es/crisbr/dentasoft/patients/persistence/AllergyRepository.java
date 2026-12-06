package es.crisbr.dentasoft.patients.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Allergies of the active clinic's patients: Hibernate and Row Level Security only ever show its own. */
public interface AllergyRepository extends JpaRepository<Allergy, UUID> {

    /** The patient's allergies in use, oldest first: ids are UUID v7, ordered by creation time. */
    List<Allergy> findAllByPatientIdAndDeletedAtIsNullOrderById(UUID patientId);

    /** Every allergy of the patient, withdrawn ones included, oldest first. */
    List<Allergy> findAllByPatientIdOrderById(UUID patientId);

    /** Whether the patient has any allergy in use. */
    boolean existsByPatientIdAndDeletedAtIsNull(UUID patientId);

    /** The patient's allergy with {@code id}, withdrawn or not: another patient's is not found. */
    Optional<Allergy> findByIdAndPatientId(UUID id, UUID patientId);
}
