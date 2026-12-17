package app.dentasoft.scheduling;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An appointment in full, with its clinical texts.
 *
 * @param locationId the room, or {@code null} while it has none
 * @param endsAt not included: another appointment may start then
 * @param specialCase why it may overlap others of its practitioner, or {@code null} if it is an ordinary one
 * @param version to send back with the next change
 */
public record AppointmentDetails(
        UUID id,
        UUID patientId,
        UUID practitionerRoleId,
        @Nullable UUID locationId,
        Instant startsAt,
        Instant endsAt,
        AppointmentStatus status,
        VisitType visitType,
        @Nullable String reason,
        @Nullable String notes,
        @Nullable SpecialCase specialCase,
        long version) {

    /** Never prints the reason nor the notes: clinical data. */
    @Override
    public String toString() {
        return "AppointmentDetails[id=" + id + ", status=" + status + "]";
    }

    /** Why the appointment is a special case, who marked it and when. */
    public record SpecialCase(String reason, UUID markedBy, Instant markedAt) {

        /** Never prints the reason. */
        @Override
        public String toString() {
            return "SpecialCase[markedBy=" + markedBy + ", markedAt=" + markedAt + "]";
        }
    }
}
