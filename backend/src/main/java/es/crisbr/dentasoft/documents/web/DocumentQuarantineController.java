package es.crisbr.dentasoft.documents.web;

import es.crisbr.dentasoft.documents.QuarantinedDocument;
import es.crisbr.dentasoft.documents.internal.DocumentRecords;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The quarantine of the active clinic, for its administrator (M05-T02, ADR 0033). */
@RestController
class DocumentQuarantineController {

    private final DocumentRecords records;

    DocumentQuarantineController(DocumentRecords records) {
        this.records = records;
    }

    /** Infected documents and those the antivirus could not check, newest first; their content is never served. */
    @GetMapping("/api/v1/clinic/documents/quarantine")
    List<QuarantinedDocument> quarantine() {
        return records.quarantine();
    }
}
