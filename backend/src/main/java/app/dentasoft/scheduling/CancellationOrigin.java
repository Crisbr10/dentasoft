package app.dentasoft.scheduling;

/**
 * Where the cancellation of an appointment came from: a closed code that its history and its event carry (ADR 0043). It says
 * from where it was cancelled and nothing of the patient: neither that they are deactivated nor why.
 */
public enum CancellationOrigin {
    /** Someone cancelled it in the agenda, also if its patient was already deactivated. */
    AGENDA,
    /**
     * Its patient's deactivation cancelled it, or an administrator did from the record of the deactivated patient: nobody
     * writes to them about it.
     */
    PATIENT_DEACTIVATION
}
