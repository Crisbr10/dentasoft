package es.crisbr.dentasoft.patients;

/** Why a deactivated patient is in use again (M04-T05, ADR 0029). A closed list, as the deactivation's. */
public enum PatientReactivationReason {
    /** The deactivation was a mistake. */
    DEACTIVATED_IN_ERROR,
    /** The patient comes back to the clinic. */
    PATIENT_RETURNED
}
