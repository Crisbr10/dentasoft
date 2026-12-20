package app.dentasoft.scheduling;

/**
 * Part of the day for the search of free slots (M06-T03). The afternoon starts at the clinic's {@code
 * afternoonStartsAt} setting, 14:00 unless it changes it; the whole slot lies inside the band.
 */
public enum SlotBand {
    /** From the opening until the afternoon starts. */
    MORNING,
    /** From the start of the afternoon until the closing. */
    AFTERNOON
}
