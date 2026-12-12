package app.dentasoft.documents.internal;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntityId;
import app.dentasoft.audit.AuditedRead;
import app.dentasoft.documents.DocumentScanStatus;
import app.dentasoft.documents.DocumentStorage;
import app.dentasoft.documents.DownloadDisposition;
import app.dentasoft.documents.DownloadUrl;
import app.dentasoft.documents.DownloadUrlLifetime;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.persistence.Document;
import app.dentasoft.documents.persistence.DocumentRepository;
import app.dentasoft.patients.PatientsInUse;
import app.dentasoft.shared.CurrentUser;
import app.dentasoft.shared.Quotas;
import app.dentasoft.tenancy.ClinicDirectory;
import app.dentasoft.tenancy.TenantContext;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Signed URLs to download the documents of a patient (M05-T03, ADR 0034). The backend checks everything here; the
 * storage only checks the signature.
 *
 * <p>What is audited is the issue of each URL, never the download itself: the storage does not tell the backend when a
 * URL is used, and one URL works as many times as it is used until it expires ({@code DENTASOFT_S3_DOWNLOAD_URL_TTL}).
 */
@Service
public class DocumentDownloads {

    private static final Logger log = LoggerFactory.getLogger(DocumentDownloads.class);

    private static final String MEMBERS =
            "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION', 'FACTURACION')";
    private static final String DOWNLOAD_URL_QUOTA = "document-download-url";
    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Madrid");

    private final DocumentRepository documents;
    private final PatientsInUse patients;
    private final DocumentStorage storage;
    private final Quotas quotas;
    private final DocumentsProperties properties;
    private final ClinicDirectory clinics;
    private final MessageSource messages;

    DocumentDownloads(
            DocumentRepository documents,
            PatientsInUse patients,
            DocumentStorage storage,
            Quotas quotas,
            DocumentsProperties properties,
            ClinicDirectory clinics,
            MessageSource messages) {
        this.documents = documents;
        this.patients = patients;
        this.storage = storage;
        this.quotas = quotas;
        this.properties = properties;
        this.clinics = clinics;
        this.messages = messages;
    }

    /**
     * A URL that downloads the document for a few minutes, under a neutral generated name such as {@code
     * radiografia-2026-12-07.jpg}: never its original name, which may hold the patient's.
     *
     * @throws DocumentDownloadLimitExceededException 429 if the user has asked for too many URLs for now
     * @throws DocumentNotFoundException 404 if the patient has no such document the user may see, or it is
     *     deactivated or in quarantine: nothing tells those apart
     * @throws DocumentNotScannedException 409 if the antivirus has not checked it yet
     * @throws InvalidDownloadUrlRequestException 400 if the longest lifetime is asked for a file to save
     * @throws org.springframework.web.ErrorResponseException 404 if the active clinic has no patient in use with
     *     {@code patientId}
     */
    @AuditedRead(AuditEntityType.DOCUMENT_DOWNLOAD_URL)
    @PreAuthorize(MEMBERS)
    @Transactional(readOnly = true)
    public DownloadUrl downloadUrl(
            UUID patientId,
            @AuditedEntityId UUID documentId,
            DownloadDisposition disposition,
            DownloadUrlLifetime lifetime) {
        Objects.requireNonNull(disposition, "disposition");
        Objects.requireNonNull(lifetime, "lifetime");
        // Before the quota: a malformed request asks for nothing.
        if (lifetime == DownloadUrlLifetime.MAXIMUM && disposition != DownloadDisposition.INLINE) {
            throw new InvalidDownloadUrlRequestException();
        }
        // First, so a 404 or a 409 counts too: guessing which documents exist costs as much as downloading them.
        requireQuota();
        patients.require(patientId);
        Document document = documents
                .findById(documentId)
                .filter(found -> found.getPatientId().equals(patientId) && found.getDeletedAt() == null)
                .filter(found -> !found.getCategory().isClinical() || DocumentRecords.hasClinicalRole())
                .filter(found -> found.getScanStatus() == DocumentScanStatus.CLEAN
                        || found.getScanStatus() == DocumentScanStatus.PENDING_SCAN)
                .orElseThrow(DocumentNotFoundException::new);
        if (document.getScanStatus() != DocumentScanStatus.CLEAN) {
            throw new DocumentNotScannedException();
        }
        StorageKey key = StorageKey.forDocument(patientId, document.getContentId());
        return storage.downloadUrl(
                key, downloadName(document), document.getMediaType().mimeType(), disposition, lifetime);
    }

    /** The category and the day it was uploaded, in the clinic's time zone, with the type's extension. */
    private String downloadName(Document document) {
        String category = messages.getMessage(
                "document.download-name." + document.getCategory().name(), null, LocaleContextHolder.getLocale());
        UUID clinic = TenantContext.current();
        ZoneId zone = clinics.timeZone(clinic).orElse(DEFAULT_ZONE);
        LocalDate day = LocalDate.ofInstant(document.getCreatedAt(), zone);
        return category + "-" + day + "." + document.getMediaType().extension();
    }

    private void requireQuota() {
        String user = CurrentUser.id().map(UUID::toString).orElseThrow();
        Quotas.Decision decision =
                quotas.tryAcquire(DOWNLOAD_URL_QUOTA, user, properties.downloadUrlsPerMinute(), Duration.ofMinutes(1));
        if (!decision.allowed()) {
            log.info("User {} reached the limit of document download URLs", user);
            throw new DocumentDownloadLimitExceededException(decision.retryAfter());
        }
    }
}
