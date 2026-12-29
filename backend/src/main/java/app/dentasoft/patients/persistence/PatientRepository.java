package app.dentasoft.patients.persistence;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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
     * The patient, locked ({@code SELECT … FOR NO KEY UPDATE}, as Hibernate writes this lock) until the caller's transaction ends. Every change of a patient's
     * clinical data takes this lock first, before reading or locking anything else of theirs: changes of one patient
     * run one after the other, and always lock in the same order, so they never deadlock.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Patient p where p.id = :id")
    Optional<Patient> findByIdForUpdate(UUID id);

    /**
     * Locks the patient until the transaction ends for taking them out of use: the only lock that waits for the
     * appointments being given to them ({@link #holdInUse}) and makes the next ones wait (ADR 0043). It says nothing
     * of the patient: read them afterwards with {@link #findByIdForUpdate}. Native SQL, because Hibernate's strongest
     * lock is weaker.
     */
    @Query(value = "SELECT id FROM patient WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<UUID> lockToTakeOutOfUse(UUID id);

    /**
     * The id of the patient if they are in use, who stays so until the transaction ends. {@code FOR KEY SHARE} only
     * clashes with {@link #lockToTakeOutOfUse}, never with an edition of the record. If it had to wait, PostgreSQL
     * checks the conditions again on the row as it was left.
     */
    @Query(
            value = "SELECT id FROM patient WHERE id = :id AND deleted_at IS NULL AND blocked_at IS NULL"
                    + " FOR KEY SHARE",
            nativeQuery = true)
    Optional<UUID> holdInUse(UUID id);

    /**
     * The patients admitted before {@code admittedBefore}, in use or deactivated, oldest record first: those whose
     * retention period may have expired (M04-T08). Blocked patients are left out, as everywhere.
     */
    List<Patient> findAllByCreatedAtBeforeOrderByRecordNumber(Instant admittedBefore);

    /**
     * A blocked patient of the active clinic (M04-T08), for the legal export only: native SQL, which the entity's
     * restriction does not filter. Row Level Security keeps it to the active clinic.
     */
    @Query(value = "SELECT * FROM patient WHERE id = :id AND blocked_at IS NOT NULL", nativeQuery = true)
    Optional<Patient> findBlockedById(UUID id);

    /**
     * Of {@code ids}, one page of the patients who are deactivated. The ids travel as one array, however many they are:
     * a parameter for each would have a limit. Blocked patients are left out, as everywhere.
     */
    @Query("select p from Patient p where p.deletedAt is not null and array_contains(:ids, p.id)")
    Page<Patient> findDeactivatedAmong(UUID[] ids, Pageable pageable);

    /** How many {@link #findDeactivatedAmong} finds in all its pages, without reading any. */
    @Query("select count(p) from Patient p where p.deletedAt is not null and array_contains(:ids, p.id)")
    long countDeactivatedAmong(UUID[] ids);

    /** What {@code ids} are called, without reading, nor decrypting, anything else of them. */
    @Query("select new app.dentasoft.patients.persistence.PatientRepository$NameRow("
            + "p.id, p.givenName, p.familyName, p.deletedAt) from Patient p where p.id in :ids")
    List<NameRow> findNames(Collection<UUID> ids);

    /** A row of {@link #findNames}. */
    record NameRow(
            UUID id,
            String givenName,
            String familyName,
            @Nullable Instant deletedAt) {

        /** Never prints the name. */
        @Override
        public String toString() {
            return "NameRow[id=" + id + "]";
        }
    }
}
