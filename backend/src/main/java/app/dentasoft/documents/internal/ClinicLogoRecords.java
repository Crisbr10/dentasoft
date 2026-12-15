package app.dentasoft.documents.internal;

import app.dentasoft.documents.ClinicLogoState;
import app.dentasoft.documents.ClinicLogoStatus;
import app.dentasoft.documents.ClinicLogos;
import app.dentasoft.documents.DocumentMediaType;
import app.dentasoft.documents.DocumentStorage;
import app.dentasoft.documents.DocumentStorageException;
import app.dentasoft.documents.DownloadDisposition;
import app.dentasoft.documents.DownloadUrl;
import app.dentasoft.documents.DownloadUrlLifetime;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.persistence.ClinicLogo;
import app.dentasoft.documents.persistence.ClinicLogoRepository;
import app.dentasoft.shared.CurrentUser;
import app.dentasoft.shared.Logging;
import app.dentasoft.shared.Quotas;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** {@link ClinicLogos}: every member of the clinic sees its logo (M05-T06, ADR 0036). */
@Service
@PreAuthorize(ClinicLogoRecords.MEMBER)
class ClinicLogoRecords implements ClinicLogos {

    static final String MEMBER = "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION', 'FACTURACION')";

    /** The name the browser gives the logo if it is saved: never the name it was uploaded with. */
    static final String DOWNLOAD_NAME = "logo.png";

    private static final String DOWNLOAD_URL_QUOTA = "logo-download-url";

    private static final Logger log = LoggerFactory.getLogger(ClinicLogoRecords.class);

    private final ClinicLogoRepository logos;
    private final DocumentStorage storage;
    private final Quotas quotas;
    private final DocumentsProperties properties;
    private final TransactionTemplate transaction;

    ClinicLogoRecords(
            ClinicLogoRepository logos,
            DocumentStorage storage,
            Quotas quotas,
            DocumentsProperties properties,
            PlatformTransactionManager transactionManager) {
        this.logos = logos;
        this.storage = storage;
        this.quotas = quotas;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setReadOnly(true);
    }

    @Override
    public ClinicLogoState state() {
        return transaction.execute(status -> LogoStates.of(logos.findAllByOrderByCreatedAtDescIdDesc()));
    }

    @Override
    public DownloadUrl downloadUrl() {
        // First, so a 404 counts too.
        requireQuota();
        Clean clean = inUse().orElseThrow(ClinicLogoNotFoundException::new);
        return storage.downloadUrl(
                StorageKey.forLogo(clean.contentId()),
                DOWNLOAD_NAME,
                DocumentMediaType.PNG.mimeType(),
                DownloadDisposition.INLINE,
                DownloadUrlLifetime.DEFAULT);
    }

    @Override
    public Optional<byte[]> cleanLogo() {
        Optional<Clean> clean = inUse();
        if (clean.isEmpty()) {
            return Optional.empty();
        }
        // Read outside any transaction: the storage may be slow, and no connection waits for it.
        try (InputStream content = storage.open(StorageKey.forLogo(clean.get().contentId()))) {
            // The copy is a PNG that may be larger than any upload: read its recorded size, and one byte more.
            byte[] bytes = content.readNBytes((int) Math.min(clean.get().size() + 1, Integer.MAX_VALUE));
            // Only the bytes the checks stored: anything else in that place is not the clean copy.
            if (bytes.length != clean.get().size()
                    || !sha256(bytes).equals(clean.get().sha256())) {
                log.warn(
                        "The clean copy of logo {} is not the one stored: the PDF goes without it",
                        clean.get().id());
                return Optional.empty();
            }
            return Optional.of(bytes);
        } catch (IOException | DocumentStorageException e) {
            log.warn(
                    "The clean copy of logo {} could not be read: the PDF goes without it",
                    clean.get().id(),
                    Logging.redacted(e));
            return Optional.empty();
        }
    }

    /** The clean copy of a logo in use, as recorded. */
    private record Clean(UUID id, UUID contentId, long size, String sha256) {}

    private Optional<Clean> inUse() {
        return transaction.execute(status -> logos.findByStatus(ClinicLogoStatus.CLEAN)
                .map(logo -> new Clean(
                        logo.getId(),
                        logo.getContentId(),
                        cleanSize(logo),
                        Objects.requireNonNullElse(logo.getCleanSha256(), ""))));
    }

    private static long cleanSize(ClinicLogo logo) {
        Long size = logo.getCleanSizeBytes();
        return size == null ? -1 : size;
    }

    private void requireQuota() {
        String user = CurrentUser.id().map(UUID::toString).orElseThrow();
        Quotas.Decision decision =
                quotas.tryAcquire(DOWNLOAD_URL_QUOTA, user, properties.downloadUrlsPerMinute(), Duration.ofMinutes(1));
        if (!decision.allowed()) {
            log.info("User {} reached the limit of logo URLs", user);
            throw new DocumentDownloadLimitExceededException(decision.retryAfter());
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
