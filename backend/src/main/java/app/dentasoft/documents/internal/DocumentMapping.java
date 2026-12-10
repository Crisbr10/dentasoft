package app.dentasoft.documents.internal;

import app.dentasoft.documents.DocumentDetails;
import app.dentasoft.documents.persistence.Document;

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
