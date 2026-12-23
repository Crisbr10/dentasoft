package app.dentasoft.scheduling;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An appointment in a list: without its reason nor its notes, which only {@link AppointmentDetails} has.
 *
 * @param patient what the patient is called, and nothing else of them; {@code null} names for a deactivated one unless
 *     {@code ADMIN_CLINICA} asks (ADR 0029)
 * @param locationId the room, or {@code null} while it has none
 * @param specialCase whether it may overlap others of its practitioner
 * @param version to send back with the next change
 */
public record AppointmentSummary(
        UUID id,
        UUID patientId,
        AppointmentPatient patient,
        UUID practitionerRoleId,
        @Nullable UUID locationId,
        Instant startsAt,
        Instant endsAt,
        AppointmentStatus status,
        VisitType visitType,
        boolean specialCase,
        long version) {

    /** Never prints the patient's name. */
    @Override
    public String toString() {
        return "AppointmentSummary[id=" + id + ", status=" + status + "]";
    }

    /** Who the appointment is for, as the agenda shows it. */
    public record AppointmentPatient(
            @Nullable String givenName, @Nullable String familyName, boolean deactivated) {

        /** Never prints the name. */
        @Override
        public String toString() {
            return "AppointmentPatient[deactivated=" + deactivated + "]";
        }
    }
}
