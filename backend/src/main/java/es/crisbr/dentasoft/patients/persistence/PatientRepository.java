package es.crisbr.dentasoft.patients.persistence;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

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

    /** Whether a deactivated patient has this blind index of their document (M04-T05). */
    boolean existsByNationalIdHashAndDeletedAtIsNotNull(String nationalIdHash);

    /** Up to ten patients in use with these names ({@link PatientSearchTerms#name}) and date of birth. */
    List<Patient> findTop10ByNameSearchAndBirthDateAndDeletedAtIsNullOrderByRecordNumber(
            String nameSearch, LocalDate birthDate);

    /**
     * The patient, locked ({@code SELECT … FOR UPDATE}) until the caller's transaction ends. Every change of a patient's
     * clinical data takes this lock first, before reading or locking anything else of theirs: changes of one patient
     * run one after the other, and always lock in the same order, so they never deadlock.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Patient p where p.id = :id")
    Optional<Patient> findByIdForUpdate(UUID id);
}
