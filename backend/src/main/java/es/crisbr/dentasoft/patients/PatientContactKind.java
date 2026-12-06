package es.crisbr.dentasoft.patients;

/** Why someone is a contact of a patient. */
public enum PatientContactKind {
    /** Parent or legal guardian of a minor or of an adult who needs one. */
    GUARDIAN,
    FAMILY,
    /** Who to call in an emergency. */
    EMERGENCY
}
