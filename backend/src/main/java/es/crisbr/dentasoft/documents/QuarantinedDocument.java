package es.crisbr.dentasoft.documents;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A document in quarantine, for the clinic's administrator (M05-T02, ADR 0033): infected, or one the antivirus could
 * not check. Its content is never served.
 *
 * @param originalName the uploaded name, or {@code null} for a clinical category: the administrator manages the
 *     quarantine, but only the clinical roles read clinical data, and a name may hold the patient's name or diagnosis
 * @param signature what the antivirus found, or {@code null} when it could not check it
 * @param deletedAt when it was deactivated, or {@code null} while it is still pending a decision
 */
public record QuarantinedDocument(
        UUID id,
        UUID patientId,
        DocumentCategory category,
        @Nullable String originalName,
        String mediaType,
        long sizeBytes,
        DocumentScanStatus scanStatus,
        @Nullable String signature,
        @Nullable Instant scannedAt,
        Instant createdAt,
        @Nullable UUID createdBy,
        @Nullable Instant deletedAt,
        @Nullable DocumentDeletionReason deletionReason) {}
