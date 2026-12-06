package es.crisbr.dentasoft.patients;

/**
 * What the clinic may write to a patient about, with their consent (ADR 0028). A closed list: the notifications
 * (M07) put every message in one of them. The clinical data needs no consent: its basis is health care.
 */
public enum ContactPurpose {
    /** Reminders of the patient's appointments. */
    APPOINTMENT_REMINDERS,
    /** Notices about the patient's care, such as a confirmation or a document ready to sign. */
    SERVICE_NOTICES,
    /** Advertising and offers. */
    MARKETING
}
