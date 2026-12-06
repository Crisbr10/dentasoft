package es.crisbr.dentasoft.patients.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/** Patients of the active clinic: Hibernate and Row Level Security only ever show its own. */
public interface PatientRepository extends JpaRepository<Patient, UUID>, JpaSpecificationExecutor<Patient> {

    /** The properties a list of patients may be sorted by. */
    Set<String> SORTABLE = Set.of("recordNumber", "familyName", "givenName", "createdAt");

    /**
     * The patients whose national identity document has this blind index ({@link NationalIds#hashOf}): an equality
     * on an indexed column, which decrypts only the rows it returns. Several when the clinic has registered the same
     * person twice; soft-deleted patients are included.
     */
    List<Patient> findAllByNationalIdHash(String nationalIdHash);

    /** Up to ten patients in use with this blind index of their document: possible duplicates. */
    List<Patient> findTop10ByNationalIdHashAndDeletedAtIsNullOrderByRecordNumber(String nationalIdHash);

    /** Up to ten patients in use with these names ({@link PatientSearchTerms#name}) and date of birth. */
    List<Patient> findTop10ByNameSearchAndBirthDateAndDeletedAtIsNullOrderByRecordNumber(
            String nameSearch, LocalDate birthDate);
}
