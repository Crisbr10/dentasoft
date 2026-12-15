package app.dentasoft.documents.internal;

import app.dentasoft.documents.ClinicLogoState;
import app.dentasoft.documents.ClinicLogoStatus;
import app.dentasoft.documents.DocumentStorage;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.StoredObject;
import app.dentasoft.documents.internal.InvalidDocumentUploadException.Problem;
import app.dentasoft.documents.persistence.ClinicLogo;
import app.dentasoft.documents.persistence.ClinicLogoRepository;
import app.dentasoft.shared.CurrentUser;
import app.dentasoft.shared.Quotas;
import app.dentasoft.tenancy.TenantContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.id.uuid.UuidVersion7Strategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The upload and the removal of the clinic's logo (M05-T06, ADR 0036), by its administrator only.
 *
 * <p>The upload, in this order: permission and quota, length, the whole file read into memory (2 MB at most), type
 * from the content (Apache Tika, PNG or JPEG only), width and height from its header, the file stored as uploaded
 * (with its SHA-256) under {@code logo-uploads}, and then the row, {@code PENDING_SCAN}. Until {@link LogoScans} finds
 * it clean, the previous logo is still the one in use.
 *
 * <p>The removal deletes every row of the clinic's logo and then their objects: a logo is not clinical data. An object
 * that cannot be deleted is recorded as an orphan.
 */
@Service
@PreAuthorize(ClinicLogoUploads.ADMIN)
public class ClinicLogoUploads {

    static final String ADMIN = "hasRole('ADMIN_CLINICA')";

    /** When the retry job tries a logo whose check right after the upload did not happen. */
    private static final Duration FIRST_RETRY = Duration.ofMinutes(1);

    private static final String UPLOAD_QUOTA = "logo-upload";

    private static final Logger log = LoggerFactory.getLogger(ClinicLogoUploads.class);

    private final DocumentStorage storage;
    private final LogoObjects objects;
    private final LogoObjectCleanup cleanup;
    private final ClinicLogoRepository logos;
    private final StorageOrphans orphans;
    private final Quotas quotas;
    private final DocumentsProperties documentsProperties;
    private final LogoProperties properties;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Autowired
    ClinicLogoUploads(
            DocumentStorage storage,
            LogoObjects objects,
            LogoObjectCleanup cleanup,
            ClinicLogoRepository logos,
            StorageOrphans orphans,
            Quotas quotas,
            DocumentsProperties documentsProperties,
            LogoProperties properties,
            ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager) {
        this.storage = storage;
        this.objects = objects;
        this.cleanup = cleanup;
        this.logos = logos;
        this.orphans = orphans;
        this.quotas = quotas;
        this.documentsProperties = documentsProperties;
        this.properties = properties;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = Clock.systemUTC();
    }

    /**
     * Stores {@code content} as the clinic's new logo, pending its checks.
     *
     * @param contentLength the declared {@code Content-Length}, or {@code -1} if there is none
     * @param content the body, read only up to {@code contentLength} bytes
     * @throws InvalidDocumentUploadException 411, 400 or 413 if the length is not valid
     * @throws DocumentUploadLimitExceededException 429 if the user has uploaded too many files for now
     * @throws InvalidLogoUploadException 415 if it is not a PNG or a JPEG, 422 if it is larger than allowed in pixels
     *     or its header cannot be read, 409 if another logo is still being checked
     */
    public ClinicLogoState upload(long contentLength, InputStream content) {
        requireQuota();
        requireLength(contentLength);
        byte[] bytes = read(content, (int) contentLength);
        LogoImages.Inspected image = LogoImages.inspect(bytes, properties.maxWidth(), properties.maxHeight());
        // Reads in a transaction of their own: Row Level Security only sees the clinic inside one.
        if (Boolean.TRUE.equals(transaction.execute(
                status -> logos.findByStatus(ClinicLogoStatus.PENDING_SCAN).isPresent()))) {
            throw new InvalidLogoUploadException(InvalidLogoUploadException.Problem.PENDING);
        }

        StorageKey key = StorageKey.forLogoUpload(UuidVersion7Strategy.INSTANCE.generateUuid(null));
        StoredObject stored = storage.store(
                key,
                new ByteArrayInputStream(bytes),
                bytes.length,
                image.mediaType().mimeType());
        ClinicLogo logo = save(key, image, stored);
        log.info("Logo {} uploaded as {}", logo.getId(), key);
        return transaction.execute(status -> LogoStates.of(logos.findAllByOrderByCreatedAtDescIdDesc()));
    }

    /** Removes the clinic's logo, the one in use and any other, with their objects. Nothing to remove is not an error. */
    public void remove() {
        // Locked: a scan finishing meanwhile waits, and then finds its logo gone.
        List<ClinicLogo> removed = transaction.execute(status -> {
            List<ClinicLogo> all = logos.findAllForUpdate();
            all.forEach(logos::delete);
            return all;
        });
        for (ClinicLogo logo : removed) {
            log.info("Logo {} removed", logo.getId());
            cleanup.deleteAll(logo);
        }
    }

    private void requireQuota() {
        String user = CurrentUser.id().map(UUID::toString).orElseThrow();
        Quotas.Decision decision =
                quotas.tryAcquire(UPLOAD_QUOTA, user, documentsProperties.uploadsPerMinute(), Duration.ofMinutes(1));
        if (!decision.allowed()) {
            log.info("User {} reached the limit of logo uploads", user);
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

    /** The whole body: no more than {@code length} bytes are read, and fewer is an interrupted upload. */
    static byte[] read(InputStream content, int length) {
        try {
            byte[] bytes = content.readNBytes(length);
            if (bytes.length != length) {
                throw new InvalidLogoUploadException(InvalidLogoUploadException.Problem.INCOMPLETE);
            }
            return bytes;
        } catch (IOException e) {
            // The client stopped sending, or the body grew past its limit: nothing is kept.
            throw new InvalidLogoUploadException(InvalidLogoUploadException.Problem.INCOMPLETE);
        }
    }

    /**
     * The row of the stored logo, and the event that checks it once committed. Earlier refused attempts are deleted,
     * with their objects once committed: only the newest is shown. If it fails, the stored file is deleted (or
     * recorded as an orphan) before the error goes on; another logo being checked meanwhile is a 409.
     */
    private ClinicLogo save(StorageKey key, LogoImages.Inspected image, StoredObject stored) {
        List<ClinicLogo> refused = new ArrayList<>();
        ClinicLogo saved;
        try {
            saved = transaction.execute(status -> {
                logos.findAllForUpdate().stream()
                        .filter(earlier ->
                                earlier.getStatus().isFinal() && earlier.getStatus() != ClinicLogoStatus.CLEAN)
                        .forEach(earlier -> {
                            logos.delete(earlier);
                            refused.add(earlier);
                        });
                ClinicLogo logo = logos.saveAndFlush(ClinicLogo.uploaded(
                        key.documentId(),
                        image.mediaType(),
                        stored.sizeBytes(),
                        stored.sha256(),
                        image.width(),
                        image.height(),
                        Instant.now(clock).plus(FIRST_RETRY)));
                events.publishEvent(new LogoUploaded(TenantContext.current(), logo.getId()));
                return logo;
            });
        } catch (RuntimeException e) {
            deleteUnsaved(key, e);
            if (e instanceof DataIntegrityViolationException) {
                throw new InvalidLogoUploadException(InvalidLogoUploadException.Problem.PENDING);
            }
            throw e;
        }
        refused.forEach(cleanup::deleteAll);
        return saved;
    }

    /** The file stored for a row that was not saved: deleted, or else recorded as an orphan. */
    private void deleteUnsaved(StorageKey key, RuntimeException cause) {
        try {
            objects.delete(key);
        } catch (RuntimeException notDeleted) {
            cause.addSuppressed(notDeleted);
            try {
                orphans.logoNotSaved(key);
            } catch (RuntimeException notRecorded) {
                cause.addSuppressed(notRecorded);
            }
        }
    }
}
