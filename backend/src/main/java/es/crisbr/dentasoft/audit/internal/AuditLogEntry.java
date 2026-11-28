package es.crisbr.dentasoft.audit.internal;

import es.crisbr.dentasoft.audit.AuditAction;
import es.crisbr.dentasoft.audit.AuditActorType;
import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditOutcome;
import es.crisbr.dentasoft.shared.UserDirectory.UserProfile;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An entry of the active clinic's audit log, as its administrator sees it.
 *
 * @param actorId the user who acted, for {@link AuditActorType#USER}; empty for the system, and possibly for the
 *     platform
 * @param actorName the user's name; empty if the clinic does not know them, or the identity provider did not answer,
 *     and never there for the system or the platform
 * @param actorEmail the user's email, under the same conditions as the name
 * @param entityId the record the entry is about; the clinic's own id for a read of one of its lists
 * @param requestId the request the entry was written in, to correlate it with the logs
 */
public record AuditLogEntry(
        UUID id,
        Instant occurredAt,
        AuditActorType actorType,
        @Nullable UUID actorId,
        @Nullable String actorName,
        @Nullable String actorEmail,
        AuditAction action,
        AuditEntityType entityType,
        UUID entityId,
        AuditOutcome outcome,
        @Nullable UUID requestId) {

    static AuditLogEntry of(AuditLogReader.StoredEntry entry, @Nullable UserProfile actor) {
        return new AuditLogEntry(
                entry.id(),
                entry.occurredAt(),
                entry.actorType(),
                entry.actorId(),
                actor == null ? null : actor.name(),
                actor == null ? null : actor.email(),
                entry.action(),
                entry.entityType(),
                entry.entityId(),
                entry.outcome(),
                entry.requestId());
    }

    /** Never prints the name or the email, should an entry end up in a log. */
    @Override
    public String toString() {
        return "AuditLogEntry[id=" + id + "]";
    }
}
