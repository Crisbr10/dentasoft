package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.AppointmentStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.jspecify.annotations.Nullable;

/**
 * The new status of an appointment.
 *
 * @param specialCase to mark it as a special case, only with {@code ARRIVED}: a missed appointment whose practitioner
 *     has another one by now needs it to come back
 * @param version the one the client read; the change is refused with 409 if it is no longer current
 */
public record AppointmentStatusRequest(
        @NotNull AppointmentStatus status,
        @Nullable @Valid SpecialCaseRequest specialCase,
        @NotNull @PositiveOrZero Long version) {}
