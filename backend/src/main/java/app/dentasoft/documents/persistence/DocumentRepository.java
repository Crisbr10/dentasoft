package app.dentasoft.documents.persistence;

import app.dentasoft.documents.DocumentCategory;
import app.dentasoft.documents.DocumentScanStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/**
 * The active clinic's documents: Hibernate and Row Level Security only ever show its own. Documents are never deleted
 * (V025), and this repository is audited ({@code @AuditedEntity}): no bulk updates.
 */
public interface DocumentRepository extends JpaRepository<Document, UUID> {

    /**
     * The patient's documents of these categories that can be shown in their list: not deactivated and not in
     * quarantine (clean or still pending their scan), newest first.
     */
    @Query("""
            select d from Document d
            where d.patientId = :patientId and d.category in :categories and d.deletedAt is null
              and d.scanStatus in (app.dentasoft.documents.DocumentScanStatus.CLEAN,
                                   app.dentasoft.documents.DocumentScanStatus.PENDING_SCAN)
            order by d.createdAt desc, d.id desc
            """)
    List<Document> findListed(UUID patientId, Collection<DocumentCategory> categories);

    /** Every document of the patient, oldest first, whatever its status: for the patient's data export. */
    List<Document> findAllByPatientIdOrderByCreatedAtAscIdAsc(UUID patientId);

    /**
     * As {@link #findAllByPatientIdOrderByCreatedAtAscIdAsc}, for a patient who is <em>blocked</em> (M04-T08, ADR
     * 0039), for the legal export only: native SQL, which the entity's {@code @SQLRestriction} does not filter. It still
     * finds nothing of a patient who is not blocked, and Row Level Security keeps it to the active clinic.
     */
    @Query(value = """
            SELECT * FROM document
            WHERE patient_id = :patientId AND patient_is_blocked(tenant_id, patient_id)
            ORDER BY created_at, id
            """, nativeQuery = true)
    List<Document> findAllOfBlockedPatient(UUID patientId);

    /** The clinic's documents in quarantine (infected or not checked), newest first, deactivated ones too. */
    List<Document> findByScanStatusInOrderByCreatedAtDescIdDesc(Collection<DocumentScanStatus> statuses);

    /** The pending documents due for another try, oldest first. */
    List<Document> findByScanStatusAndNextScanAtLessThanEqualOrderByNextScanAt(
            DocumentScanStatus status, Instant now, Limit limit);

    /** The document, locked until the transaction ends: for a scan result or a deactivation. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Document d where d.id = :id")
    Optional<Document> findForUpdate(UUID id);
}
