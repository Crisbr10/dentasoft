package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.internal.PractitionerSchedules.ScheduleTimes;
import jakarta.validation.constraints.NotNull;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A new slot of a practitioner's weekly schedule, in the clinic's wall-clock time. Times count in whole minutes:
 * seconds are dropped before anything is checked.
 *
 * @param dayOfWeek {@code MONDAY} to {@code SUNDAY}
 * @param startTime as {@code HH:mm}, inside one of the clinic's opening slots of the day, as {@code endTime}
 * @param endTime not included, after {@code startTime}
 * @param validFrom the first day it applies
 * @param validTo the last day it applies, included, not before {@code validFrom}; missing with no end
 */
public record PractitionerScheduleRequest(
        @NotNull UUID practitionerRoleId,
        @NotNull DayOfWeek dayOfWeek,
        @NotNull LocalTime startTime,
        @NotNull LocalTime endTime,
        @NotNull LocalDate validFrom,
        @Nullable LocalDate validTo) {

    ScheduleTimes toTimes() {
        return new ScheduleTimes(startTime, endTime, validFrom, validTo);
    }
}
