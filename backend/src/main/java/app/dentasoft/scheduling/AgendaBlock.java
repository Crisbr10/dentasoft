package app.dentasoft.scheduling;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A period when a practitioner, a room or the whole clinic is not available (M06-T03, ADR 0040).
 *
 * @param practitionerRoleId only for {@link BlockScope#PRACTITIONER}
 * @param locationId only for {@link BlockScope#ROOM}
 * @param endsAt not included
 * @param version to send back with the next change
 */
public record AgendaBlock(
        UUID id,
        BlockScope scope,
        @Nullable UUID practitionerRoleId,
        @Nullable UUID locationId,
        BlockReason reason,
        Instant startsAt,
        Instant endsAt,
        long version) {}
