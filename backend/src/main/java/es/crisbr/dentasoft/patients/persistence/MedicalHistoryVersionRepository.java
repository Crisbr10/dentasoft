package es.crisbr.dentasoft.patients.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Copies of the active clinic's medical histories: Hibernate and Row Level Security only ever show its own. Only
 * {@link ClinicalHistoryRecorder} stores them.
 */
public interface MedicalHistoryVersionRepository extends JpaRepository<MedicalHistoryVersion, UUID> {

    /** Every copy of the history, oldest first. */
    List<MedicalHistoryVersion> findAllByMedicalHistoryIdOrderByRecordVersion(UUID medicalHistoryId);
}
