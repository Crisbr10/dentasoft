package app.dentasoft.scheduling.web;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The new room of an appointment.
 *
 * @param locationId the room; missing to leave it without one
 * @param version the one the client read; the change is refused with 409 if it is no longer current
 */
public record AppointmentLocationRequest(
        @Nullable UUID locationId, @NotNull @PositiveOrZero Long version) {}
