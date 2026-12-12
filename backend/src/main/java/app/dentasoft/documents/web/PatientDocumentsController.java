package app.dentasoft.documents.web;

import app.dentasoft.documents.DocumentCategory;
import app.dentasoft.documents.DocumentDetails;
import app.dentasoft.documents.DownloadDisposition;
import app.dentasoft.documents.DownloadUrl;
import app.dentasoft.documents.DownloadUrlLifetime;
import app.dentasoft.documents.internal.DocumentDownloads;
import app.dentasoft.documents.internal.DocumentRecords;
import app.dentasoft.documents.internal.DocumentUploads;
import app.dentasoft.shared.ApiSecurity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The documents of a patient (M05-T02, ADR 0033). */
@RestController
@RequestMapping(PatientDocumentsController.PATH)
class PatientDocumentsController {

    static final String PATH = "/api/v1/clinic/patients/{patientId}/documents";

    private final DocumentUploads uploads;
    private final DocumentRecords records;
    private final DocumentDownloads downloads;

    PatientDocumentsController(DocumentUploads uploads, DocumentRecords records, DocumentDownloads downloads) {
        this.uploads = uploads;
        this.records = records;
        this.downloads = downloads;
    }

    /** The patient's documents the user may see: clean or pending their scan, newest first. */
    // Named apart from other "list" operations, so the generated client keeps their names.
    @GetMapping
    List<DocumentDetails> listDocuments(@PathVariable UUID patientId) {
        return records.listOfPatient(patientId);
    }

    /**
     * A URL that downloads a clean document for a few minutes, straight from the storage, under a neutral name: as a
     * file ({@code ATTACHMENT}, the default) or to be shown by the browser ({@code INLINE}). Each one issued is
     * audited; the download itself is not (ADR 0034). A POST: it records something and is never cached or prefetched.
     *
     * <p>The URL works for the configured time, 2 minutes by default. The PDF viewer asks for {@code lifetime=MAXIMUM},
     * 5 minutes, with {@code INLINE} only: the browser may read a large PDF in parts on the same URL.
     */
    @PostMapping("/{documentId}/download-url")
    DocumentDownloadUrlResponse issueDocumentDownloadUrl(
            @PathVariable UUID patientId,
            @PathVariable UUID documentId,
            @RequestParam(defaultValue = "ATTACHMENT") DownloadDisposition disposition,
            @RequestParam(defaultValue = "DEFAULT") DownloadUrlLifetime lifetime) {
        DownloadUrl url = downloads.downloadUrl(patientId, documentId, disposition, lifetime);
        return new DocumentDownloadUrlResponse(url.uri(), url.expiresAt());
    }

    /** Deactivates a document with its reason: it is never deleted. */
    @PostMapping("/{documentId}/deactivation")
    ResponseEntity<Void> deactivateDocument(
            @PathVariable UUID patientId,
            @PathVariable UUID documentId,
            @Valid @RequestBody DocumentDeactivationRequest body) {
        records.deactivate(patientId, documentId, body.reason());
        return ResponseEntity.noContent().build();
    }

    /**
     * Uploads a document: the file is the raw body ({@code application/octet-stream}, with its {@code Content-Length})
     * and its type is detected from the content, never from its name or the declared type. It stays {@code
     * PENDING_SCAN} until the antivirus answers.
     */
    @PostMapping(consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<DocumentDetails> upload(
            @PathVariable UUID patientId,
            @RequestParam DocumentCategory category,
            // Checked by the service, after the patient: a missing name is a 400 like an invalid one.
            @RequestHeader(name = ApiSecurity.FILE_NAME_HEADER, required = false) @Nullable String fileName,
            HttpServletRequest request)
            throws IOException {
        DocumentDetails document =
                uploads.upload(patientId, category, fileName, request.getContentLengthLong(), request.getInputStream());
        // Relative, with the context path: never built from the request's Host header.
        URI uri = URI.create(
                request.getContextPath() + "/api/v1/clinic/patients/" + patientId + "/documents/" + document.id());
        return ResponseEntity.created(uri).body(document);
    }
}
