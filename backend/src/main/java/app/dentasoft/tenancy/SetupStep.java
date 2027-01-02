package app.dentasoft.tenancy;

/** What a new clinic needs before its first appointment (M00-T29), in the order in which it is done. */
public enum SetupStep {
    /** The clinic opens at some time of the week. */
    OPENING_HOURS,
    /** It has an active treatment room. */
    ROOMS,
    /** Somebody else has access to it, or is invited. */
    TEAM,
    /** It has an active practitioner. */
    PRACTITIONERS,
    /** An active practitioner has a weekly schedule that has not ended. */
    SCHEDULES
}
