package app.dentasoft.tenancy;

/**
 * The views the agenda opens with (M06-T05, V033). Here and not in {@code identity}, whose users choose one, because the
 * clinic's settings hold the default and {@code identity} already depends on this module.
 */
public enum AgendaView {
    /** One day, with a column for each practitioner. */
    DAY,
    /** One day, with a column for each treatment room and one for the appointments without a room. */
    DAY_ROOM,
    /** The week of one practitioner. */
    WEEK
}
