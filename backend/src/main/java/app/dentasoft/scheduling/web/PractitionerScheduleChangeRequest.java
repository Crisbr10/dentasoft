package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.internal.PractitionerSchedules.ScheduleTimes;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.LocalDate;
import java.time.LocalTime;
import org.jspecify.annotations.Nullable;

/**
 * New times or validity of a slot, as in {@link PractitionerScheduleRequest}: its practitioner and day never change.
 *
 * @param version the version the client read; the change is refused with 409 if it is no longer current
 */
public record PractitionerScheduleChangeRequest(
        @NotNull LocalTime startTime,
        @NotNull LocalTime endTime,
        @NotNull LocalDate validFrom,
        @Nullable LocalDate validTo,
        @NotNull @PositiveOrZero Long version) {

    ScheduleTimes toTimes() {
        return new ScheduleTimes(startTime, endTime, validFrom, validTo);
    }
}
