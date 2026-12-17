package app.dentasoft.scheduling;

/** What an appointment is for, to filter and count them. The free text is the appointment's reason. */
public enum VisitType {
    FIRST_VISIT,
    CHECK_UP,
    TREATMENT,
    EMERGENCY,
    OTHER
}
