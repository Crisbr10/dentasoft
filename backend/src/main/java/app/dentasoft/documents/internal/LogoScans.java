package app.dentasoft.documents.internal;

import app.dentasoft.documents.ClinicLogoStatus;
import app.dentasoft.documents.DocumentMediaType;
import app.dentasoft.documents.DocumentStorage;
import app.dentasoft.documents.DocumentStorageException;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.StoredObject;
import app.dentasoft.documents.persistence.ClinicLogo;
import app.dentasoft.documents.persistence.ClinicLogoRepository;
import app.dentasoft.shared.Logging;
import app.dentasoft.tenancy.ActiveClinicIds;
import app.dentasoft.tenancy.ClinicTransactions;
import app.dentasoft.tenancy.TenantContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * The checks of an uploaded logo (M05-T06, ADR 0036), right after its upload commits and again every minute while it
 * is pending, as for documents ({@link DocumentScans}):
 *
 * <ol>
 *   <li>ClamAV scans the file <em>as uploaded</em>: only an explicit {@code OK} goes on. Scanning it first means
 *       ClamAV sees what was really sent, and nothing unchecked ever reaches the image decoder.
 *   <li>The image is decoded and encoded again as a PNG without metadata ({@link LogoImages#clean}), stored as the
 *       clean copy under {@code {clinic}/logo/{content}}.
 *   <li>In one transaction, with the logos locked, the new one becomes {@code CLEAN} and the previous ones are
 *       deleted: until then the previous logo is still the one in use.
 * </ol>
 *
 * <p>Infected, not checked, or not decodable ({@code INVALID_IMAGE}): the logo is never served, and the file as
 * uploaded is deleted. Once a logo is final, its file as uploaded is no longer needed and is deleted too. Storage and
 * ClamAV are used outside any transaction; a logo removed meanwhile is left gone, and what was stored for it deleted.
 */
@Component
class LogoScans {

    private static final Logger log = LoggerFactory.getLogger(LogoScans.class);

    private final ClinicLogoRepository logos;
    private final DocumentStorage storage;
    private final LogoObjectCleanup cleanup;
    private final ClamdClient clamd;
    private final ClinicTransactions transactions;
    private final ActiveClinicIds clinics;
    private final ClamavProperties clamav;
    private final LogoProperties properties;
    private final Clock clock;

    @Autowired
    LogoScans(
            ClinicLogoRepository logos,
            DocumentStorage storage,
            LogoObjectCleanup cleanup,
            ClamdClient clamd,
            ClinicTransactions transactions,
            ActiveClinicIds clinics,
            ClamavProperties clamav,
            LogoProperties properties) {
        this(logos, storage, cleanup, clamd, transactions, clinics, clamav, properties, Clock.systemUTC());
    }

    LogoScans(
            ClinicLogoRepository logos,
            DocumentStorage storage,
            LogoObjectCleanup cleanup,
            ClamdClient clamd,
            ClinicTransactions transactions,
            ActiveClinicIds clinics,
            ClamavProperties clamav,
            LogoProperties properties,
            Clock clock) {
        this.logos = logos;
        this.storage = storage;
        this.cleanup = cleanup;
        this.clamd = clamd;
        this.transactions = transactions;
        this.clinics = clinics;
        this.clamav = clamav;
        this.properties = properties;
        this.clock = clock;
    }

    /** Checks an uploaded logo as soon as its row is committed. If it fails, the retry job tries it again. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUploaded(LogoUploaded uploaded) {
        try {
            check(uploaded.clinicId(), uploaded.logoId());
        } catch (RuntimeException e) {
            log.warn("Check of logo {} failed: it will be tried again", uploaded.logoId(), Logging.redacted(e));
        }
    }

    /** The retry job: once across replicas, every {@code dentasoft.clamav.retry-interval}. */
    @Scheduled(
            fixedDelayString = "${dentasoft.clamav.retry-interval:PT1M}",
            initialDelayString = "${dentasoft.clamav.retry-interval:PT1M}")
    @SchedulerLock(name = "logo-scan-retry")
    public void retryDueOnSchedule() {
        retryDue();
    }

    /** Tries again the pending logos whose next try is due, clinic by clinic. */
    void retryDue() {
        for (UUID clinic : clinics.activeClinicIds()) {
            List<UUID> due;
            try {
                due = due(clinic);
            } catch (RuntimeException e) {
                log.warn("Retry of the logo checks of clinic {} failed", clinic, Logging.redacted(e));
                continue;
            }
            // One logo that fails does not hold back the others.
            for (UUID logo : due) {
                try {
                    check(clinic, logo);
                } catch (RuntimeException e) {
                    log.warn("Retry of the check of logo {} failed", logo, Logging.redacted(e));
                }
            }
        }
    }

    private List<UUID> due(UUID clinic) {
        return transactions.call(
                clinic,
                () -> logos
                        .findByStatusAndNextScanAtLessThanEqualOrderByNextScanAt(
                                ClinicLogoStatus.PENDING_SCAN, Instant.now(clock), Limit.of(clamav.retryBatchSize()))
                        .stream()
                        .map(ClinicLogo::getId)
                        .toList());
    }

    /** What is checked of a pending logo: its content and type. */
    private record Pending(UUID contentId, DocumentMediaType mediaType) {}

    /** What the checks gave: the verdict, and the clean copy if ClamAV found nothing and the image could be decoded. */
    private record Checked(
            @Nullable ClamdVerdict verdict, @Nullable StoredObject cleanCopy) {}

    /**
     * Checks one pending logo of {@code clinic} and records the result. Does nothing if it is no longer pending. Call
     * it without an active clinic or a transaction.
     */
    void check(UUID clinic, UUID logoId) {
        Optional<Pending> pending = transactions.call(
                clinic,
                () -> logos.findById(logoId)
                        .filter(logo -> logo.getStatus() == ClinicLogoStatus.PENDING_SCAN)
                        .map(logo -> new Pending(logo.getContentId(), logo.getMediaType())));
        if (pending.isEmpty()) {
            return;
        }
        Checked checked = checksOrNoVerdict(clinic, logoId, pending.get());
        List<ClinicLogo> replaced = new ArrayList<>();
        Optional<ClinicLogoStatus> result = transactions.call(clinic, () -> record(logoId, checked, replaced));
        boolean gone = result.isEmpty()
                && transactions.call(clinic, () -> logos.findById(logoId)).isEmpty();
        TenantContext.runAs(clinic, () -> afterRecord(logoId, pending.get().contentId(), result, gone, replaced));
    }

    /**
     * The checks, or no verdict if they fail in a way nobody expected: recorded as a try all the same, so the logo
     * waits longer each time and is given up in the end, instead of staying pending for ever.
     */
    private Checked checksOrNoVerdict(UUID clinic, UUID logoId, Pending pending) {
        try {
            return TenantContext.callAs(clinic, () -> checks(logoId, pending));
        } catch (RuntimeException e) {
            log.warn("The checks of logo {} failed", logoId, Logging.redacted(e));
            return new Checked(null, null);
        }
    }

    /** Scans the file as uploaded and, only if ClamAV found nothing, stores its clean copy. */
    private Checked checks(UUID logoId, Pending pending) {
        Optional<byte[]> original = read(StorageKey.forLogoUpload(pending.contentId()), logoId);
        if (original.isEmpty()) {
            return new Checked(null, null);
        }
        ClamdVerdict verdict;
        try {
            verdict = clamd.scan(new ByteArrayInputStream(original.get()));
        } catch (IOException e) {
            log.warn("clamd gave no verdict on logo {}", logoId, Logging.redacted(e));
            return new Checked(null, null);
        }
        if (!(verdict instanceof ClamdVerdict.Clean)) {
            return new Checked(verdict, null);
        }
        Optional<byte[]> clean =
                LogoImages.clean(original.get(), pending.mediaType(), properties.maxWidth(), properties.maxHeight());
        if (clean.isEmpty()) {
            return new Checked(verdict, null);
        }
        Optional<StoredObject> stored = storeCleanCopy(StorageKey.forLogo(pending.contentId()), clean.get(), logoId);
        // Not stored now: no verdict, so it is tried again.
        return stored.map(copy -> new Checked(verdict, copy)).orElseGet(() -> new Checked(null, null));
    }

    /** The file as uploaded, or empty if the storage could not give it now. */
    private Optional<byte[]> read(StorageKey key, UUID logoId) {
        try (InputStream content = storage.open(key)) {
            byte[] bytes = content.readNBytes((int) LogoProperties.HARD_MAX_SIZE.toBytes() + 1);
            if (bytes.length > LogoProperties.HARD_MAX_SIZE.toBytes()) {
                throw new IOException("The stored logo is larger than any logo can be");
            }
            return Optional.of(bytes);
        } catch (IOException | DocumentStorageException e) {
            log.warn("The file of logo {} could not be read for its checks", logoId, Logging.redacted(e));
            return Optional.empty();
        }
    }

    /**
     * Stores the clean copy. The copy of an image is always the same bytes, so if a check before this one (another
     * replica, or a try that stopped before recording) already stored it, that one is used.
     */
    private Optional<StoredObject> storeCleanCopy(StorageKey key, byte[] png, UUID logoId) {
        try {
            return Optional.of(
                    storage.store(key, new ByteArrayInputStream(png), png.length, DocumentMediaType.PNG.mimeType()));
        } catch (DocumentStorageException notStored) {
            Optional<byte[]> existing = existing(key, png.length);
            if (existing.isPresent() && sha256(existing.get()).equals(sha256(png))) {
                return Optional.of(new StoredObject(key, png.length, sha256(png)));
            }
            log.warn("The clean copy of logo {} could not be stored", logoId, Logging.redacted(notStored));
            return Optional.empty();
        }
    }

    private Optional<byte[]> existing(StorageKey key, int expectedLength) {
        try (InputStream content = storage.open(key)) {
            // One byte more than the copy: a longer object is not the same copy.
            return Optional.of(content.readNBytes(expectedLength + 1));
        } catch (IOException | DocumentStorageException e) {
            return Optional.empty();
        }
    }

    /**
     * Records the result with the clinic's logos locked, and fills {@code replaced} with the logos the new one
     * replaces. Empty if the logo is gone or was already final.
     */
    private Optional<ClinicLogoStatus> record(UUID logoId, Checked checked, List<ClinicLogo> replaced) {
        List<ClinicLogo> all = logos.findAllForUpdate();
        ClinicLogo logo = all.stream()
                .filter(candidate -> candidate.getId().equals(logoId))
                .findFirst()
                .orElse(null);
        if (logo == null || logo.getStatus().isFinal()) {
            return Optional.empty();
        }
        Instant now = Instant.now(clock);
        StoredObject cleanCopy = checked.cleanCopy();
        switch (checked.verdict()) {
            case ClamdVerdict.Clean clean
            when cleanCopy != null -> {
                for (ClinicLogo other : all) {
                    if (!other.getId().equals(logoId)) {
                        logos.delete(other);
                        replaced.add(other);
                    }
                }
                // The previous logo goes before the new one is CLEAN: at most one is (V026).
                logos.flush();
                logo.cleaned(cleanCopy.sizeBytes(), cleanCopy.sha256(), now);
                log.info("Logo {} is clean and in use; it replaces {} earlier logos", logoId, replaced.size());
            }
            case ClamdVerdict.Clean clean -> {
                logo.invalidImage(now);
                log.warn("Logo {} is clean but could not be decoded as an image", logoId);
            }
            case ClamdVerdict.Found found
            when found.notChecked() -> {
                logo.scanFailed(found.signature(), now);
                log.warn("Logo {} could not be checked by the antivirus: {}", logoId, found.signature());
            }
            case ClamdVerdict.Found found -> {
                logo.scannedInfected(found.signature(), now);
                log.warn("Logo {} is infected with {}: never served", logoId, found.signature());
            }
            case ClamdVerdict.TooLarge tooLarge -> {
                logo.scanFailed(null, now);
                log.warn("Logo {} is larger than clamd accepts", logoId);
            }
            case null -> notDone(logo, now);
        }
        return Optional.of(logo.getStatus());
    }

    /** No verdict: tried again later, with a growing wait, or given up. */
    private void notDone(ClinicLogo logo, Instant now) {
        if (!now.isBefore(logo.getCreatedAt().plus(clamav.giveUpAfter()))) {
            logo.scanFailed(null, now);
            log.warn("Logo {} was never checked: given up", logo.getId());
            return;
        }
        logo.scanNotDone(now.plus(DocumentScans.waitAfter(logo.getScanAttempts())));
    }

    /**
     * Deletes what is no longer needed once the result is committed: the objects of the logos replaced, the file as
     * uploaded of a final logo and, if the logo was removed meanwhile, its clean copy too.
     */
    private void afterRecord(
            UUID logoId, UUID contentId, Optional<ClinicLogoStatus> result, boolean gone, List<ClinicLogo> replaced) {
        replaced.forEach(cleanup::deleteAll);
        if (result.isEmpty()) {
            if (gone) {
                cleanup.deleteAll(logoId, contentId);
            }
            return;
        }
        if (result.get().isFinal()) {
            cleanup.delete(StorageKey.forLogoUpload(contentId), logoId);
        }
        if (result.get() != ClinicLogoStatus.CLEAN && result.get().isFinal()) {
            cleanup.delete(StorageKey.forLogo(contentId), logoId);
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
