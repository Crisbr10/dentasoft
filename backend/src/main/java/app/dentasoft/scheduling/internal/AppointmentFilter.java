package app.dentasoft.scheduling.internal;

import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.VisitType;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Which appointments a list holds: those that match every filter given.
 *
 * @param from those that start at this instant or later
 * @param to those that start before this instant
 */
public record AppointmentFilter(
        @Nullable Instant from,
        @Nullable Instant to,
        @Nullable UUID practitionerRoleId,
        @Nullable UUID locationId,
        @Nullable UUID patientId,
        @Nullable AppointmentStatus status,
        @Nullable VisitType visitType) {}
