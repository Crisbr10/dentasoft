package app.dentasoft.tenancy;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

/**
 * What the agenda needs of the active clinic (M06-T03, ADR 0040): its time zone, its opening hours and the settings of
 * the search of free slots. Always the clinic of {@link TenantContext}.
 *
 * <p>For any member of the clinic.
 */
public interface ClinicAgendaSettings {

    /** The active clinic's settings, read in one go. */
    Settings current();

    /** The view the agenda opens with for whoever has not chosen one (M06-T05). */
    AgendaView defaultView();

    /**
     * @param zone the clinic's time zone, in which its wall-clock times are its own
     * @param slotStepMinutes free slots start at multiples of it, in minutes from midnight; it divides an hour
     * @param afternoonStartsAt when the morning ends and the afternoon starts
     * @param openingHours by day, then by opening time; empty while the clinic has not set them
     */
    record Settings(ZoneId zone, int slotStepMinutes, LocalTime afternoonStartsAt, List<OpeningSlot> openingHours) {

        public Settings {
            openingHours = List.copyOf(openingHours);
        }
    }

    /** An opening slot of a day of the week, in wall-clock time; the closing time is not included. */
    record OpeningSlot(DayOfWeek dayOfWeek, LocalTime openingTime, LocalTime closingTime) {}
}
