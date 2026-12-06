package es.crisbr.dentasoft.patients.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Contacts of the active clinic's patients: Hibernate and Row Level Security only ever show its own. */
public interface PatientContactRepository extends JpaRepository<PatientContact, UUID> {

    /** Every contact of the patient, withdrawn ones included, oldest first: ids are UUID v7. */
    List<PatientContact> findAllByPatientIdOrderById(UUID patientId);
}
