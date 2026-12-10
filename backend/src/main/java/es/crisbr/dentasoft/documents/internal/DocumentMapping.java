package es.crisbr.dentasoft.documents.internal;

import es.crisbr.dentasoft.documents.DocumentDetails;
import es.crisbr.dentasoft.documents.persistence.Document;

/** Turns documents into what the API returns. */
final class DocumentMapping {

    private DocumentMapping() {}

    static DocumentDetails details(Document document) {
        return new DocumentDetails(
                document.getId(),
                document.getPatientId(),
                document.getCategory(),
                document.getOriginalName(),
                document.getMediaType().mimeType(),
                document.getSizeBytes(),
                document.getSha256(),
                document.getScanStatus(),
                document.getCreatedAt(),
                document.getCreatedBy());
    }
}
