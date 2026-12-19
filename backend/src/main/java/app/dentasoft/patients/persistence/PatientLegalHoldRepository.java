package app.dentasoft.patients.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** The active clinic's legal holds: Hibernate and Row Level Security only ever show its own. */
public interface PatientLegalHoldRepository extends JpaRepository<PatientLegalHold, UUID> {

    /** Every hold of the patient, active or released, oldest first. */
    List<PatientLegalHold> findAllByPatientIdOrderByCreatedAtAscIdAsc(UUID patientId);

    /** Whether the patient has an active hold. */
    boolean existsByPatientIdAndReleasedAtIsNull(UUID patientId);

    /** Which of these patients have an active hold. */
    @Query(
            "select distinct h.patientId from PatientLegalHold h where h.patientId in :patientIds and h.releasedAt is null")
    Set<UUID> findPatientsWithActiveHold(Collection<UUID> patientIds);
}
