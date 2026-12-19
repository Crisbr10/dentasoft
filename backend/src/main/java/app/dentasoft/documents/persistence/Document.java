package app.dentasoft.documents.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.documents.DocumentCategory;
import app.dentasoft.documents.DocumentDeletionReason;
import app.dentasoft.documents.DocumentMediaType;
import app.dentasoft.documents.DocumentScanStatus;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.SQLRestriction;
import org.jspecify.annotations.Nullable;

/**
 * A document of a patient ({@code document}, V025, ADR 0033): the metadata of a file whose content is in the storage
 * under {@link #storageKey()}. What was uploaded never changes (every such column is {@code updatable = false}, and the
 * database only lets the application update the scan and the deactivation).
 *
 * <p>It is served only when {@link #isServable()}: {@link DocumentScanStatus#CLEAN} and not deactivated.
 *
 * <p>No setters and no {@code toString()}: the original name is personal data.
 */
@Entity
// The rows of a blocked patient are gone with the patient (M04-T08, ADR 0039).
@SQLRestriction("NOT patient_is_blocked(tenant_id, patient_id)")
@AuditedEntity(AuditEntityType.DOCUMENT)
@Table(name = "document")
public class Document extends TenantScopedEntity {

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, updatable = false, length = 20)
    private DocumentCategory category;

    @Column(name = "content_id", nullable = false, updatable = false)
    private UUID contentId;

    @Convert(converter = EncryptedColumns.DocumentOriginalName.class)
    @Column(name = "original_name", nullable = false, updatable = false)
    private String originalName;

    @Convert(converter = MediaTypeConverter.class)
    @Column(name = "media_type", nullable = false, updatable = false, length = 50)
    private DocumentMediaType mediaType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "sha256", nullable = false, updatable = false, length = 64)
    private String sha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "scan_status", nullable = false, length = 20)
    private DocumentScanStatus scanStatus;

    @Column(name = "scan_attempts", nullable = false)
    private int scanAttempts;

    @Column(name = "next_scan_at")
    private @Nullable Instant nextScanAt;

    @Column(name = "scanned_at")
    private @Nullable Instant scannedAt;

    @Column(name = "scan_signature", length = 200)
    private @Nullable String scanSignature;

    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "deletion_reason", length = 30)
    private @Nullable DocumentDeletionReason deletionReason;

    @Column(name = "deleted_by")
    private @Nullable UUID deletedBy;

    protected Document() {}

    private Document(
            UUID patientId,
            DocumentCategory category,
            UUID contentId,
            String originalName,
            DocumentMediaType mediaType,
            long sizeBytes,
            String sha256,
            Instant firstScanAt) {
        this.patientId = patientId;
        this.category = category;
        this.contentId = contentId;
        this.originalName = originalName;
        this.mediaType = mediaType;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.scanStatus = DocumentScanStatus.PENDING_SCAN;
        this.nextScanAt = firstScanAt;
    }

    /**
     * A document whose content was just stored under {@code StorageKey.forDocument(patientId, contentId)}, pending its
     * scan.
     *
     * @param firstScanAt when the retry job tries it if the scan right after the upload does not happen
     */
    public static Document uploaded(
            UUID patientId,
            DocumentCategory category,
            UUID contentId,
            String originalName,
            DocumentMediaType mediaType,
            long sizeBytes,
            String sha256,
            Instant firstScanAt) {
        return new Document(
                Objects.requireNonNull(patientId, "patientId"),
                Objects.requireNonNull(category, "category"),
                Objects.requireNonNull(contentId, "contentId"),
                Objects.requireNonNull(originalName, "originalName"),
                Objects.requireNonNull(mediaType, "mediaType"),
                sizeBytes,
                Objects.requireNonNull(sha256, "sha256"),
                Objects.requireNonNull(firstScanAt, "firstScanAt"));
    }

    /** ClamAV found nothing. */
    public void scannedClean(Instant at) {
        finishScan(DocumentScanStatus.CLEAN, null, at);
    }

    /** ClamAV found {@code signature}: the document goes to quarantine. */
    public void scannedInfected(String signature, Instant at) {
        finishScan(DocumentScanStatus.INFECTED, Objects.requireNonNull(signature, "signature"), at);
    }

    /**
     * ClamAV could not check it, or the retries ran out.
     *
     * @param signature what ClamAV reported, if anything (a {@code Heuristics.*} name, never data of the patient)
     */
    public void scanFailed(@Nullable String signature, Instant at) {
        finishScan(DocumentScanStatus.SCAN_FAILED, signature, at);
    }

    /** ClamAV did not answer: the document stays pending and is tried again at {@code nextAt}. */
    public void scanNotDone(Instant nextAt) {
        requirePending();
        scanAttempts++;
        nextScanAt = Objects.requireNonNull(nextAt, "nextAt");
    }

    private void finishScan(DocumentScanStatus status, @Nullable String signature, Instant at) {
        requirePending();
        scanAttempts++;
        scanStatus = status;
        scanSignature = signature;
        scannedAt = Objects.requireNonNull(at, "at");
        nextScanAt = null;
    }

    private void requirePending() {
        if (scanStatus.isFinal()) {
            throw new IllegalStateException("The scan of document " + getId() + " is already final");
        }
    }

    /** Deactivates it. Its content stays in the storage. */
    public void deactivate(DocumentDeletionReason reason, @Nullable UUID by, Instant at) {
        if (deletedAt != null) {
            throw new IllegalStateException("Document " + getId() + " is already deactivated");
        }
        deletionReason = Objects.requireNonNull(reason, "reason");
        deletedBy = by;
        deletedAt = Objects.requireNonNull(at, "at");
    }

    /** Whether it can be listed and downloaded: clean and not deactivated. */
    public boolean isServable() {
        return scanStatus == DocumentScanStatus.CLEAN && deletedAt == null;
    }

    /** Where its content is. Needs the active clinic to be the document's. */
    public StorageKey storageKey() {
        return StorageKey.forDocument(patientId, contentId);
    }

    public UUID getPatientId() {
        return patientId;
    }

    public DocumentCategory getCategory() {
        return category;
    }

    public UUID getContentId() {
        return contentId;
    }

    /** The file's name as uploaded: personal data. Never log it. */
    public String getOriginalName() {
        return originalName;
    }

    public DocumentMediaType getMediaType() {
        return mediaType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getSha256() {
        return sha256;
    }

    public DocumentScanStatus getScanStatus() {
        return scanStatus;
    }

    public int getScanAttempts() {
        return scanAttempts;
    }

    public @Nullable Instant getNextScanAt() {
        return nextScanAt;
    }

    public @Nullable Instant getScannedAt() {
        return scannedAt;
    }

    public @Nullable String getScanSignature() {
        return scanSignature;
    }

    public @Nullable Instant getDeletedAt() {
        return deletedAt;
    }

    public @Nullable DocumentDeletionReason getDeletionReason() {
        return deletionReason;
    }

    public @Nullable UUID getDeletedBy() {
        return deletedBy;
    }
}
