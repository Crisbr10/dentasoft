package es.crisbr.dentasoft.audit.internal;

import es.crisbr.dentasoft.audit.AuditAction;
import es.crisbr.dentasoft.audit.AuditEntityType;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Which entries of the active clinic's audit log to read; a missing value does not filter.
 *
 * @param actorId only the entries of this user
 * @param from only the entries from this instant on
 * @param to only the entries before this instant
 */
public record AuditLogFilter(
        @Nullable UUID actorId,
        @Nullable AuditAction action,
        @Nullable AuditEntityType entityType,
        @Nullable Instant from,
        @Nullable Instant to) {

    /** Every entry. */
    public static final AuditLogFilter NONE = new AuditLogFilter(null, null, null, null, null);

    /** Whether the period is empty by construction: it ends before it begins. */
    boolean endsBeforeItBegins() {
        return from != null && to != null && to.isBefore(from);
    }
}
