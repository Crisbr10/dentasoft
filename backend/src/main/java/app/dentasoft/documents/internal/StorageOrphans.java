package app.dentasoft.documents.internal;

import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.persistence.StorageOrphan;
import app.dentasoft.documents.persistence.StorageOrphanRepository;
import app.dentasoft.shared.Logging;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records the objects stored without their document, for the physical deletion (M04-T08, ADR 0033). In a transaction
 * of its own: the one of the document has just failed.
 */
@Component
class StorageOrphans {

    private static final Logger log = LoggerFactory.getLogger(StorageOrphans.class);

    private final StorageOrphanRepository orphans;

    StorageOrphans(StorageOrphanRepository orphans) {
        this.orphans = orphans;
    }

    /**
     * Notes that the object under {@code key} has no document. If even that fails, the key (identifiers only) goes to
     * the log, so the object is never lost track of. Never throws.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void documentNotSaved(StorageKey key) {
        try {
            orphans.saveAndFlush(StorageOrphan.documentNotSaved(key));
            log.warn("Stored object {} has no document: recorded for the physical deletion", key);
        } catch (RuntimeException e) {
            log.error("Stored object {} has no document and could not be recorded", key, Logging.redacted(e));
            throw new OrphanNotRecordedException(e);
        }
    }

    /**
     * Notes that the object under {@code key}, of the clinic's logo, has no row because it could not be saved (M05-T06).
     * Never throws but {@link OrphanNotRecordedException}, which the caller ignores.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logoNotSaved(StorageKey key) {
        record(StorageOrphan.logoNotSaved(key), key, "has no logo");
    }

    /**
     * Notes that the object under {@code key}, of a logo that is gone, could not be deleted (M05-T06). Never throws
     * but {@link OrphanNotRecordedException}, which the caller ignores.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logoNotDeleted(StorageKey key) {
        record(StorageOrphan.logoNotDeleted(key), key, "of a logo that is gone was not deleted");
    }

    private void record(StorageOrphan orphan, StorageKey key, String what) {
        try {
            orphans.saveAndFlush(orphan);
            log.warn("Stored object {} {}: recorded for deletion", key, what);
        } catch (RuntimeException e) {
            log.error("Stored object {} {} and could not be recorded", key, what, Logging.redacted(e));
            throw new OrphanNotRecordedException(e);
        }
    }

    /** The orphan could not be recorded: its transaction is rolled back, and the caller ignores it. */
    static final class OrphanNotRecordedException extends RuntimeException {
        OrphanNotRecordedException(Throwable cause) {
            super("The orphan could not be recorded", cause);
        }
    }
}
