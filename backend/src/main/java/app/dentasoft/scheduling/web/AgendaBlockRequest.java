package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.BlockReason;
import app.dentasoft.scheduling.BlockScope;
import app.dentasoft.scheduling.internal.AgendaBlocks.NewBlock;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A new block. Its times are instants (ISO 8601), as those of appointments: a whole day is from its midnight to the
 * next one, in the clinic's time zone.
 *
 * @param practitionerRoleId only, and required, for {@code PRACTITIONER}
 * @param locationId only, and required, for {@code ROOM}
 * @param endsAt not included; after {@code startsAt}, and at most 366 days later
 */
public record AgendaBlockRequest(
        @NotNull BlockScope scope,
        @Nullable UUID practitionerRoleId,
        @Nullable UUID locationId,
        @NotNull BlockReason reason,
        @NotNull Instant startsAt,
        @NotNull Instant endsAt) {

    NewBlock toBlock() {
        return new NewBlock(scope, practitionerRoleId, locationId, reason, startsAt, endsAt);
    }
}
