package es.crisbr.dentasoft.patients;

/**
 * Why a patient is deactivated (M04-T05, ADR 0029). A closed list: free text could hold health data. None of them
 * deletes anything: the records are kept for the clinic's retention period.
 */
public enum PatientDeactivationReason {
    /** Another record of the same person is the one in use. */
    DUPLICATE,
    /** The record was created by mistake. */
    ENTERED_IN_ERROR,
    /** The patient is now cared for by another clinic. */
    TRANSFERRED,
    /** The patient has died. */
    DECEASED,
    /** The patient asked to stop being a patient of the clinic. */
    PATIENT_REQUEST,
    /** The patient no longer comes to the clinic. */
    NO_LONGER_ATTENDING
}
