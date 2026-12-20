package app.dentasoft.scheduling;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A free slot (M06-T03, ADR 0040), with the clinic's UTC offset at that moment: in the hour that happens twice when the
 * clock goes back, the offset tells the two apart. It reserves nothing: giving the appointment checks again, and
 * answers 409 if someone took the slot meanwhile.
 *
 * @param endsAt not included
 * @param locationId the room asked for, also free; {@code null} when the search named none
 */
public record AvailableSlot(
        OffsetDateTime startsAt,
        OffsetDateTime endsAt,
        UUID practitionerRoleId,
        @Nullable UUID locationId) {}
