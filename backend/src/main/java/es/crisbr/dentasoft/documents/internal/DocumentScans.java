package es.crisbr.dentasoft.documents.internal;

import es.crisbr.dentasoft.documents.DocumentScanStatus;
import es.crisbr.dentasoft.documents.DocumentStorage;
import es.crisbr.dentasoft.documents.DocumentStorageException;
import es.crisbr.dentasoft.documents.StorageKey;
import es.crisbr.dentasoft.documents.persistence.Document;
import es.crisbr.dentasoft.documents.persistence.DocumentRepository;
import es.crisbr.dentasoft.shared.Logging;
import es.crisbr.dentasoft.tenancy.ActiveClinicIds;
import es.crisbr.dentasoft.tenancy.ClinicTransactions;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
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
 * The antivirus scan of the documents (M05-T02, ADR 0033): right after an upload commits, and again every minute for
 * those still pending whose next try is due. Only an explicit {@code OK} of {@code clamd} makes a document {@code
 * CLEAN}; while it does not answer, the document stays {@code PENDING_SCAN}, with a growing wait between tries, until
 * {@code dentasoft.clamav.give-up-after} turns it into {@code SCAN_FAILED}.
 *
 * <p>The content is read from the storage and sent to {@code clamd} outside any transaction; only the result is written
 * in one, with the document locked. A document whose scan is already final is left as it is, so the listener and the
 * job never undo each other.
 */
@Component
class DocumentScans {

    private static final Logger log = LoggerFactory.getLogger(DocumentScans.class);

    /** The longest wait between two tries. */
    private static final Duration MAX_WAIT = Duration.ofHours(1);

    private final DocumentRepository documents;
    private final DocumentStorage storage;
    private final ClamdClient clamd;
    private final ClinicTransactions transactions;
    private final ActiveClinicIds clinics;
    private final ClamavProperties properties;
    private final Clock clock;

    @Autowired
    DocumentScans(
            DocumentRepository documents,
            DocumentStorage storage,
            ClamdClient clamd,
            ClinicTransactions transactions,
            ActiveClinicIds clinics,
            ClamavProperties properties) {
        this(documents, storage, clamd, transactions, clinics, properties, Clock.systemUTC());
    }

    DocumentScans(
            DocumentRepository documents,
            DocumentStorage storage,
            ClamdClient clamd,
            ClinicTransactions transactions,
            ActiveClinicIds clinics,
            ClamavProperties properties,
            Clock clock) {
        this.documents = documents;
        this.storage = storage;
        this.clamd = clamd;
        this.transactions = transactions;
        this.clinics = clinics;
        this.properties = properties;
        this.clock = clock;
    }

    /** Scans an uploaded document as soon as its row is committed. If it fails, the retry job tries it again. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUploaded(DocumentUploaded uploaded) {
        try {
            scan(uploaded.clinicId(), uploaded.documentId());
        } catch (RuntimeException e) {
            log.warn("Scan of document {} failed: it will be tried again", uploaded.documentId(), Logging.redacted(e));
        }
    }

    /** The retry job: once across replicas, every {@code dentasoft.clamav.retry-interval}. */
    @Scheduled(
            fixedDelayString = "${dentasoft.clamav.retry-interval:PT1M}",
            initialDelayString = "${dentasoft.clamav.retry-interval:PT1M}")
    @SchedulerLock(name = "document-scan-retry")
    public void retryDueOnSchedule() {
        retryDue();
    }

    /** Tries again the pending documents whose next try is due, clinic by clinic. */
    void retryDue() {
        for (UUID clinic : clinics.activeClinicIds()) {
            try {
                for (UUID document : due(clinic)) {
                    scan(clinic, document);
                }
            } catch (RuntimeException e) {
                log.warn("Retry of the scans of clinic {} failed", clinic, Logging.redacted(e));
            }
        }
    }

    private List<UUID> due(UUID clinic) {
        return transactions.call(
                clinic,
                () -> documents
                        .findByScanStatusAndNextScanAtLessThanEqualOrderByNextScanAt(
                                DocumentScanStatus.PENDING_SCAN,
                                Instant.now(clock),
                                Limit.of(properties.retryBatchSize()))
                        .stream()
                        .map(Document::getId)
                        .toList());
    }

    /**
     * Scans one pending document of {@code clinic} and records the result. Does nothing if it is no longer pending.
     * Call it without an active clinic or a transaction.
     */
    void scan(UUID clinic, UUID documentId) {
        Optional<StorageKey> key = transactions.call(
                clinic,
                () -> documents
                        .findById(documentId)
                        .filter(document -> document.getScanStatus() == DocumentScanStatus.PENDING_SCAN)
                        .map(Document::storageKey));
        if (key.isEmpty()) {
            return;
        }
        Optional<ClamdVerdict> verdict = TenantContext.callAs(clinic, () -> verdictOn(key.get(), documentId));
        transactions.run(clinic, () -> record(documentId, verdict));
    }

    /** The verdict of {@code clamd}, or empty if it or the storage could not give one now. */
    private Optional<ClamdVerdict> verdictOn(StorageKey key, UUID documentId) {
        try (InputStream content = storage.open(key)) {
            return Optional.of(clamd.scan(content));
        } catch (ClamdUnavailableException e) {
            log.warn("clamd gave no verdict on document {}", documentId, Logging.redacted(e));
        } catch (IOException | DocumentStorageException e) {
            log.warn("The content of document {} could not be read for its scan", documentId, Logging.redacted(e));
        }
        return Optional.empty();
    }

    private void record(UUID documentId, Optional<ClamdVerdict> verdict) {
        Document document = documents.findForUpdate(documentId).orElse(null);
        if (document == null || document.getScanStatus().isFinal()) {
            return;
        }
        Instant now = Instant.now(clock);
        switch (verdict.orElse(null)) {
            case ClamdVerdict.Clean clean -> {
                document.scannedClean(now);
                log.info("Document {} is clean", documentId);
            }
            case ClamdVerdict.Found found
            when found.notChecked() -> {
                document.scanFailed(found.signature(), now);
                log.warn("Document {} could not be checked by the antivirus: {}", documentId, found.signature());
            }
            case ClamdVerdict.Found found -> {
                document.scannedInfected(found.signature(), now);
                log.warn("Document {} is infected with {}: in quarantine", documentId, found.signature());
            }
            case ClamdVerdict.TooLarge tooLarge -> {
                document.scanFailed(null, now);
                log.warn("Document {} is larger than clamd accepts", documentId);
            }
            case null -> notDone(document, now);
        }
    }

    /** No verdict: tried again later, with a growing wait, or given up. */
    private void notDone(Document document, Instant now) {
        if (!now.isBefore(document.getCreatedAt().plus(properties.giveUpAfter()))) {
            document.scanFailed(null, now);
            log.warn("Document {} was never scanned: given up", document.getId());
            return;
        }
        document.scanNotDone(now.plus(waitAfter(document.getScanAttempts())));
    }

    /** 1, 2, 4… minutes after the attempts made so far, at most an hour. */
    static Duration waitAfter(int attempts) {
        if (attempts >= 6) {
            return MAX_WAIT;
        }
        Duration wait = Duration.ofMinutes(1L << attempts);
        return wait.compareTo(MAX_WAIT) > 0 ? MAX_WAIT : wait;
    }
}
