package app.dentasoft.patients;

/**
 * Why a patient is kept from being blocked or destroyed when their retention period expires (M04-T08, ADR 0039). A
 * closed list; the details go in the hold's encrypted note.
 */
public enum LegalHoldReason {
    /** A claim by or against the patient. */
    CLAIM,
    /** A judicial proceeding the records may be needed for. */
    JUDICIAL_PROCEEDING,
    /** A request of an authority (a court, the data protection authority, the health inspection…). */
    AUTHORITY_REQUEST
}
