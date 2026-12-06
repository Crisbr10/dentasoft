package es.crisbr.dentasoft.patients.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * Copies of the active clinic's medical histories: Hibernate and Row Level Security only ever show its own. Only
 * {@link ClinicalHistoryRecorder} stores them.
 */
public interface MedicalHistoryVersionRepository extends JpaRepository<MedicalHistoryVersion, UUID> {

    /** Every copy of the history, oldest first. */
    List<MedicalHistoryVersion> findAllByMedicalHistoryIdOrderByRecordVersion(UUID medicalHistoryId);

    /** When the patient's medical history last changed; empty if it was never recorded. */
    @Query("""
            select max(v.createdAt) from MedicalHistoryVersion v
            where v.medicalHistoryId in (select h.id from MedicalHistory h where h.patientId = :patientId)
            """)
    Optional<Instant> findLastChangeOfPatient(UUID patientId);
}
