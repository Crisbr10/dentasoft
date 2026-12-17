package app.dentasoft.scheduling.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Who with, where and when an appointment is.
 *
 * @param locationId the room, or {@code null} for none yet
 * @param endsAt not included: another appointment may start then
 * @param specialCaseReason why it may overlap other appointments of the practitioner, which marks it as a special case;
 *     {@code null} for an ordinary one
 */
public record Slot(
        UUID practitionerRoleId,
        @Nullable UUID locationId,
        Instant startsAt,
        Instant endsAt,
        @Nullable String specialCaseReason) {

    /** As the database checks it (V027). */
    private static final Duration LONGEST = Duration.ofHours(12);

    /** A wrong year, or one the database cannot store, is refused like any other invalid interval. */
    private static final Instant EARLIEST = Instant.parse("2000-01-01T00:00:00Z");

    private static final Instant LATEST = Instant.parse("2100-01-01T00:00:00Z");

    public Slot {
        // What the column keeps, so a time that comes back from the client is equal to the stored one.
        startsAt = startsAt.truncatedTo(ChronoUnit.MICROS);
        endsAt = endsAt.truncatedTo(ChronoUnit.MICROS);
        if (startsAt.isBefore(EARLIEST)
                || endsAt.isAfter(LATEST)
                || !endsAt.isAfter(startsAt)
                || Duration.between(startsAt, endsAt).compareTo(LONGEST) > 0) {
            throw new AppointmentException(AppointmentProblem.INVALID_INTERVAL);
        }
    }

    /** Never prints the special case's reason. */
    @Override
    public String toString() {
        return "Slot[practitionerRoleId=" + practitionerRoleId + ", locationId=" + locationId + "]";
    }
}
