package app.dentasoft.scheduling;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A status an appointment was given.
 *
 * @param fromStatus the status it had, or {@code null} when the appointment was given
 */
public record AppointmentStatusEntry(
        @Nullable AppointmentStatus fromStatus,
        AppointmentStatus toStatus,
        Instant changedAt,
        @Nullable UUID changedBy) {}
