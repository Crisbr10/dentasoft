package app.dentasoft.scheduling;

/**
 * Where the cancellation of an appointment came from: a closed code that events carry (ADR 0043). It never says why a
 * patient was deactivated.
 */
public enum CancellationOrigin {
    /** Someone cancelled it in the agenda. */
    AGENDA,
    /** Its patient was deactivated, which cancels every appointment still to come: nobody writes to them about it. */
    PATIENT_DEACTIVATION
}
