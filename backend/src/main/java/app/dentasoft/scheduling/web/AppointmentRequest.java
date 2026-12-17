package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.VisitType;
import app.dentasoft.scheduling.internal.Booking;
import app.dentasoft.scheduling.internal.Slot;
import app.dentasoft.shared.NoControlCharacters;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A new appointment. Text is stripped, and blank text becomes {@code null}; line breaks are kept.
 *
 * @param locationId the room; missing to give the appointment without one, and choose it later
 * @param endsAt after {@code startsAt}, and at most 12 hours later
 * @param reason why the patient comes
 * @param specialCase to let it overlap other appointments of the practitioner
 */
public record AppointmentRequest(
        @NotNull UUID patientId,
        @NotNull UUID practitionerRoleId,
        @Nullable UUID locationId,
        @NotNull Instant startsAt,
        @NotNull Instant endsAt,
        @NotNull VisitType visitType,

        @Nullable @NoControlCharacters(allowLineBreaks = true) @Size(max = 500)
        String reason,

        @Nullable @NoControlCharacters(allowLineBreaks = true) @Size(max = 2000)
        String notes,

        @Nullable @Valid SpecialCaseRequest specialCase) {

    public AppointmentRequest {
        reason = clean(reason);
        notes = clean(notes);
    }

    Booking toBooking() {
        return new Booking(
                patientId,
                new Slot(practitionerRoleId, locationId, startsAt, endsAt, SpecialCaseRequest.reasonOf(specialCase)),
                visitType,
                reason,
                notes);
    }

    private static @Nullable String clean(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /** Never prints clinical data, should a request end up in a log. */
    @Override
    public String toString() {
        return "AppointmentRequest[visitType=" + visitType + "]";
    }
}
