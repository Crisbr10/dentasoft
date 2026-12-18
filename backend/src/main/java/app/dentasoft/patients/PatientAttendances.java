package app.dentasoft.patients;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * When a patient was last attended, as the module that has their appointments knows it, for their retention period (ADR
 * 0029). That module implements it, because it already depends on this one.
 */
public interface PatientAttendances {

    /** When their last attended appointment in the active clinic started; empty without any. Not authorized. */
    Optional<Instant> lastOf(UUID patientId);

    /**
     * Whether the patient has an appointment still to come in the active clinic, one that keeps its slot: such a
     * patient is not blocked (M04-T08). Not authorized.
     */
    boolean hasUpcoming(UUID patientId);
}
