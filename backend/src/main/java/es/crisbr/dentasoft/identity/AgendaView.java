package es.crisbr.dentasoft.identity;

import com.fasterxml.jackson.annotation.JsonCreator;

/** The calendar views the agenda opens with (M06-T05): one day or one week. */
public enum AgendaView {
    DAY,
    WEEK;

    /**
     * Only the exact name: by default Jackson would also take a position ({@code "1"} for {@code WEEK}), so the list
     * would not be closed. Anything else is a 400.
     */
    @JsonCreator
    public static AgendaView fromJson(String name) {
        return valueOf(name);
    }
}
