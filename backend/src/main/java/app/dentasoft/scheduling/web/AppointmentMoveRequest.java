package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.internal.Slot;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The whole new place of an appointment: every value, also the ones that do not change.
 *
 * @param locationId the room; missing to leave it without one
 * @param specialCase to mark it as a special case. A marked one whose time or practitioner changes loses its mark
 *     unless it comes here again with its reason
 * @param version the one the client read; the change is refused with 409 if it is no longer current
 */
public record AppointmentMoveRequest(
        @NotNull UUID practitionerRoleId,
        @Nullable UUID locationId,
        @NotNull Instant startsAt,
        @NotNull Instant endsAt,
        @Nullable @Valid SpecialCaseRequest specialCase,
        @NotNull @PositiveOrZero Long version) {

    Slot toSlot() {
        return new Slot(practitionerRoleId, locationId, startsAt, endsAt, SpecialCaseRequest.reasonOf(specialCase));
    }
}
