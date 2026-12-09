package es.crisbr.dentasoft.documents.internal;

import es.crisbr.dentasoft.documents.DocumentCategory;
import es.crisbr.dentasoft.documents.DocumentDeletionReason;
import es.crisbr.dentasoft.documents.DocumentScanStatus;
import es.crisbr.dentasoft.documents.persistence.Document;
import es.crisbr.dentasoft.documents.persistence.DocumentRepository;
import es.crisbr.dentasoft.patients.PatientDataExportSection;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * The patient's documents in their data export (ADR 0029): every document, whatever its category, scan status or
 * deactivation, with its original name decrypted. Only the record: the files themselves are not in the JSON document,
 * and neither are the storage key nor the content hash, which are the clinic's own references.
 */
@Component
@Order(800)
class DocumentsExportSection implements PatientDataExportSection {

    private final DocumentRepository documents;

    DocumentsExportSection(DocumentRepository documents) {
        this.documents = documents;
    }

    @Override
    public String name() {
        return "documents";
    }

    @Override
    public Set<String> tables() {
        return Set.of("document");
    }

    @Override
    public List<ExportedDocument> content(UUID patientId) {
        return documents.findAllByPatientIdOrderByCreatedAtAscIdAsc(patientId).stream()
                .map(ExportedDocument::of)
                .toList();
    }

    /** A document of the patient, deactivated or in quarantine ones included. */
    record ExportedDocument(
            UUID id,
            DocumentCategory category,
            String originalName,
            String mediaType,
            long sizeBytes,
            DocumentScanStatus scanStatus,
            @Nullable Instant scannedAt,
            Instant createdAt,
            UUID createdBy,
            @Nullable Instant deletedAt,
            @Nullable DocumentDeletionReason deletionReason) {

        static ExportedDocument of(Document document) {
            return new ExportedDocument(
                    document.getId(),
                    document.getCategory(),
                    document.getOriginalName(),
                    document.getMediaType().mimeType(),
                    document.getSizeBytes(),
                    document.getScanStatus(),
                    document.getScannedAt(),
                    document.getCreatedAt(),
                    document.getCreatedBy(),
                    document.getDeletedAt(),
                    document.getDeletionReason());
        }

        /** Never prints the original name, which may carry the patient's. */
        @Override
        public String toString() {
            return "ExportedDocument[id=" + id + "]";
        }
    }
}
