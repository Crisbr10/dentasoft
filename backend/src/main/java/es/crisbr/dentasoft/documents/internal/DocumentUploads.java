package es.crisbr.dentasoft.documents.internal;

import es.crisbr.dentasoft.documents.DocumentCategory;
import es.crisbr.dentasoft.documents.DocumentDetails;
import es.crisbr.dentasoft.documents.DocumentMediaType;
import es.crisbr.dentasoft.documents.DocumentStorage;
import es.crisbr.dentasoft.documents.StorageKey;
import es.crisbr.dentasoft.documents.StoredObject;
import es.crisbr.dentasoft.documents.internal.InvalidDocumentUploadException.Problem;
import es.crisbr.dentasoft.documents.persistence.Document;
import es.crisbr.dentasoft.documents.persistence.DocumentRepository;
import es.crisbr.dentasoft.patients.PatientsInUse;
import es.crisbr.dentasoft.shared.CurrentUser;
import es.crisbr.dentasoft.shared.Quotas;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.id.uuid.UuidVersion7Strategy;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The upload of a document of a patient (M05-T02, ADR 0033), in this order: permission and quota, the patient, length
 * and name, type from the content (Apache Tika), storage (with its SHA-256) and then the row, {@code PENDING_SCAN}. The content is read as
 * it arrives, never whole into memory or a file, and nothing is stored if any check fails before.
 *
 * <p>Storing the content happens outside any transaction: a slow upload never holds a database connection. If the row
 * cannot be saved afterwards, the stored object is recorded as an orphan ({@link StorageOrphans}).
 */
@Service
public class DocumentUploads {

    /**
     * Who may upload a document of {@code #category}: clinical ones, the clinical roles only, as the medical history
     * (M04-T03); administrative ones, every role but {@code FACTURACION}.
     */
    static final String UPLOADERS = "#category.clinical ? hasAnyRole('ODONTOLOGO', 'HIGIENISTA')"
            + " : hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION')";

    /** How long the content's first bytes are kept for Tika to read them again. */
    private static final int DETECTION_BUFFER = 64 * 1024;

    /** When the retry job tries a document whose scan right after the upload did not happen. */
    private static final Duration FIRST_RETRY = Duration.ofMinutes(1);

    private static final String UPLOAD_QUOTA = "document-upload";

    private static final Logger log = LoggerFactory.getLogger(DocumentUploads.class);

    private final DocumentStorage storage;
    private final DocumentRepository documents;
    private final StorageOrphans orphans;
    private final PatientsInUse patients;
    private final Quotas quotas;
    private final DocumentsProperties properties;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Autowired
    DocumentUploads(
            DocumentStorage storage,
            DocumentRepository documents,
            StorageOrphans orphans,
            PatientsInUse patients,
            Quotas quotas,
            DocumentsProperties properties,
            ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager) {
        this(storage, documents, orphans, patients, quotas, properties, events, transactionManager, Clock.systemUTC());
    }

    DocumentUploads(
            DocumentStorage storage,
            DocumentRepository documents,
            StorageOrphans orphans,
            PatientsInUse patients,
            Quotas quotas,
            DocumentsProperties properties,
            ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.storage = storage;
        this.documents = documents;
        this.orphans = orphans;
        this.patients = patients;
        this.quotas = quotas;
        this.properties = properties;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * Stores {@code content} as a document of the patient, pending its scan.
     *
     * @param fileNameHeader the {@code X-File-Name} header: the original name, percent-encoded; {@code null} if missing
     * @param contentLength the declared {@code Content-Length}, or {@code -1} if there is none
     * @param content the body, read only up to {@code contentLength} bytes
     * @throws InvalidDocumentUploadException 411, 400 or 413 if the length or the name are not valid
     * @throws DocumentUploadLimitExceededException 429 if the user has uploaded too many documents for now
     * @throws UnsupportedDocumentTypeException 415 if the content is not a JPEG, a PNG or a PDF
     * @throws org.springframework.web.ErrorResponseException 404 if the active clinic has no patient in use with
     *     {@code patientId}
     */
    @PreAuthorize(UPLOADERS)
    public DocumentDetails upload(
            UUID patientId,
            DocumentCategory category,
            @Nullable String fileNameHeader,
            long contentLength,
            InputStream content) {
        requireQuota();
        patients.require(patientId);
        requireLength(contentLength);
        String originalName = UploadedFileName.decode(fileNameHeader);

        InputStream buffered = new BufferedInputStream(content, DETECTION_BUFFER);
        DocumentMediaType type = detect(buffered);
        StorageKey key = StorageKey.forDocument(patientId, UuidVersion7Strategy.INSTANCE.generateUuid(null));
        StoredObject stored = storage.store(key, buffered, contentLength, type.mimeType());

        Document document = save(key, category, originalName, type, stored);
        log.info("Document {} uploaded for patient {} as {}", document.getId(), patientId, key);
        return DocumentMapping.details(document);
    }

    private void requireQuota() {
        String user = CurrentUser.id().map(UUID::toString).orElseThrow();
        Quotas.Decision decision =
                quotas.tryAcquire(UPLOAD_QUOTA, user, properties.uploadsPerMinute(), Duration.ofMinutes(1));
        if (!decision.allowed()) {
            log.info("User {} reached the limit of document uploads", user);
            throw new DocumentUploadLimitExceededException(decision.retryAfter());
        }
    }

    private void requireLength(long contentLength) {
        if (contentLength < 0) {
            throw new InvalidDocumentUploadException(Problem.LENGTH_REQUIRED);
        }
        if (contentLength == 0) {
            throw new InvalidDocumentUploadException(Problem.EMPTY);
        }
        if (contentLength > properties.maxSize().toBytes()) {
            throw new InvalidDocumentUploadException(Problem.TOO_LARGE);
        }
    }

    private static DocumentMediaType detect(InputStream content) {
        try {
            return DocumentTypeDetector.detect(content).orElseThrow(UnsupportedDocumentTypeException::new);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the start of the document", e);
        }
    }

    /**
     * The row of the stored content, and the event that scans it once committed. If it fails, the object is recorded
     * as an orphan before the error goes on.
     */
    private Document save(
            StorageKey key,
            DocumentCategory category,
            String originalName,
            DocumentMediaType type,
            StoredObject stored) {
        try {
            return transaction.execute(status -> {
                patients.require(key.patientId());
                Document document = documents.save(Document.uploaded(
                        key.patientId(),
                        category,
                        key.documentId(),
                        originalName,
                        type,
                        stored.sizeBytes(),
                        stored.sha256(),
                        Instant.now(clock).plus(FIRST_RETRY)));
                events.publishEvent(new DocumentUploaded(TenantContext.current(), document.getId()));
                return document;
            });
        } catch (RuntimeException e) {
            try {
                orphans.documentNotSaved(key);
            } catch (RuntimeException notRecorded) {
                e.addSuppressed(notRecorded);
            }
            throw e;
        }
    }
}
