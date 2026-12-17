package app.dentasoft.scheduling;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An appointment in a list: without its reason nor its notes, which only {@link AppointmentDetails} has.
 *
 * @param locationId the room, or {@code null} while it has none
 * @param specialCase whether it may overlap others of its practitioner
 * @param version to send back with the next change
 */
public record AppointmentSummary(
        UUID id,
        UUID patientId,
        UUID practitionerRoleId,
        @Nullable UUID locationId,
        Instant startsAt,
        Instant endsAt,
        AppointmentStatus status,
        VisitType visitType,
        boolean specialCase,
        long version) {}
