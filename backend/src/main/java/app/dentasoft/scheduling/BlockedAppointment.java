package app.dentasoft.scheduling;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An appointment that keeps its slot inside a block: identifiers and times only, no patient data. The block cancels
 * nothing; reception decides what to do with it.
 */
public record BlockedAppointment(
        UUID id, UUID practitionerRoleId, @Nullable UUID locationId, Instant startsAt, Instant endsAt) {}
