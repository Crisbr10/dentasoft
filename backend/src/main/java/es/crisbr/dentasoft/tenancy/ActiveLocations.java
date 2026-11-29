package es.crisbr.dentasoft.tenancy;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * The active clinic's treatment rooms, for other modules (M02-T10 and later). A deactivated room is never chosen for
 * something new ({@link #requireActive}), and is ignored where it was chosen before ({@link #activeAmong}): rooms are
 * never deleted.
 *
 * <p>For any member of the clinic.
 */
public interface ActiveLocations {

    /**
     * Checks that the room with {@code id} may be chosen for something new. Locks it until the caller's transaction
     * ends, so it cannot be deactivated between this check and the commit; that transaction must not be read-only.
     * Let the exception propagate: it marks the caller's transaction for rollback.
     *
     * @throws LocationUnavailableException if the clinic has no room with {@code id}, or it is inactive
     */
    void requireActive(UUID id);

    /** The ids among {@code ids} of the clinic's active rooms; another clinic's ids and inactive rooms are left out. */
    Set<UUID> activeAmong(Collection<UUID> ids);
}
