package app.dentasoft.documents.internal;

import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.persistence.ClinicLogo;
import app.dentasoft.shared.Logging;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Deletes the objects of logos that are gone, or of a file no longer needed (M05-T06, ADR 0036). Never throws: an
 * object that cannot be deleted is recorded as an orphan ({@code LOGO_NOT_DELETED}), or at least logged by its key.
 * Call it after the transaction that deleted or changed the rows has committed, with the logo's clinic active.
 */
@Component
class LogoObjectCleanup {

    private static final Logger log = LoggerFactory.getLogger(LogoObjectCleanup.class);

    private final LogoObjects objects;
    private final StorageOrphans orphans;

    LogoObjectCleanup(LogoObjects objects, StorageOrphans orphans) {
        this.objects = objects;
        this.orphans = orphans;
    }

    /** Both objects of a logo that is gone: as uploaded and its clean copy, if it had one. */
    void deleteAll(ClinicLogo logo) {
        deleteAll(logo.getId(), logo.getContentId());
    }

    /** Both objects of the logo {@code logoId}, whose content is {@code contentId}. */
    void deleteAll(UUID logoId, UUID contentId) {
        for (StorageKey key : List.of(StorageKey.forLogoUpload(contentId), StorageKey.forLogo(contentId))) {
            delete(key, logoId);
        }
    }

    /** One object of the logo {@code logoId}. */
    void delete(StorageKey key, UUID logoId) {
        try {
            objects.delete(key);
        } catch (RuntimeException e) {
            log.warn("Object {} of logo {} could not be deleted", key, logoId, Logging.redacted(e));
            try {
                orphans.logoNotDeleted(key);
            } catch (RuntimeException notRecorded) {
                // StorageOrphans has logged the key already.
            }
        }
    }
}
