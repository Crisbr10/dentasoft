package es.crisbr.dentasoft.documents.internal;

import es.crisbr.dentasoft.documents.StorageKey;
import es.crisbr.dentasoft.documents.persistence.StorageOrphan;
import es.crisbr.dentasoft.documents.persistence.StorageOrphanRepository;
import es.crisbr.dentasoft.shared.Logging;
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

    /** The orphan could not be recorded: its transaction is rolled back, and the caller ignores it. */
    static final class OrphanNotRecordedException extends RuntimeException {
        OrphanNotRecordedException(Throwable cause) {
            super("The orphan could not be recorded", cause);
        }
    }
}
