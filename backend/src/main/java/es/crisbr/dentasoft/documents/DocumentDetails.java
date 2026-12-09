package es.crisbr.dentasoft.documents;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A document of a patient, as the API returns it (M05-T02). Never its content nor where it is stored: a document is
 * downloaded only when {@code CLEAN}, with a signed URL (M05-T03).
 *
 * @param originalName the file's name as uploaded: personal data
 * @param mediaType the type detected from the content
 * @param sha256 the SHA-256 of the content, in hexadecimal
 */
public record DocumentDetails(
        UUID id,
        UUID patientId,
        DocumentCategory category,
        String originalName,
        String mediaType,
        long sizeBytes,
        String sha256,
        DocumentScanStatus scanStatus,
        Instant createdAt,
        @Nullable UUID createdBy) {}
