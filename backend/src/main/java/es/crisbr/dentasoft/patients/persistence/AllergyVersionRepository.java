package es.crisbr.dentasoft.patients.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * Copies of the active clinic's allergies: Hibernate and Row Level Security only ever show its own. Only {@link
 * ClinicalHistoryRecorder} stores them.
 */
public interface AllergyVersionRepository extends JpaRepository<AllergyVersion, UUID> {

    /**
     * Every copy of every allergy of the patient, withdrawn ones included: by allergy, oldest first (ids are UUID v7),
     * and by version.
     */
    @Query("""
            select v from AllergyVersion v
            where v.allergyId in (select a.id from Allergy a where a.patientId = :patientId)
            order by v.allergyId, v.recordVersion
            """)
    List<AllergyVersion> findAllOfPatient(UUID patientId);
}
