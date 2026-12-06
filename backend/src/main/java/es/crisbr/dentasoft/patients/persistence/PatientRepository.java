package es.crisbr.dentasoft.patients.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Patients of the active clinic: Hibernate and Row Level Security only ever show its own. */
public interface PatientRepository extends JpaRepository<Patient, UUID> {

    /**
     * The patients whose national identity document has this blind index ({@link NationalIds#hashOf}): an equality
     * on an indexed column, which decrypts only the rows it returns. Several when the clinic has registered the same
     * person twice; soft-deleted patients are included.
     */
    List<Patient> findAllByNationalIdHash(String nationalIdHash);
}
