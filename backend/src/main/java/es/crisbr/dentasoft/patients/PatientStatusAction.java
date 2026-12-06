package es.crisbr.dentasoft.patients;

/** A change of a patient's status (M04-T05, ADR 0029): the patient is never deleted, only deactivated. */
public enum PatientStatusAction {
    /** The patient is deactivated: only {@code ADMIN_CLINICA} still finds them. */
    DEACTIVATED,
    /** A deactivated patient is in use again, exactly as they were. */
    REACTIVATED
}
