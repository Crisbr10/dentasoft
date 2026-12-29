package app.dentasoft.scheduling;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A status an appointment was given.
 *
 * @param fromStatus the status it had, or {@code null} when the appointment was given
 * @param cancellationOrigin where the cancellation was made from; {@code null} for any other status, and for the
 *     cancellations stored before the origin was (V034)
 */
public record AppointmentStatusEntry(
        @Nullable AppointmentStatus fromStatus,
        AppointmentStatus toStatus,
        Instant changedAt,
        @Nullable UUID changedBy,
        @Nullable CancellationOrigin cancellationOrigin) {}
