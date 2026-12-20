package app.dentasoft.scheduling;

/** What a block takes out of the agenda (V031, M06-T03). */
public enum BlockScope {
    /** One practitioner. */
    PRACTITIONER,
    /** One treatment room. */
    ROOM,
    /** The whole clinic: every practitioner and every room. */
    CLINIC
}
