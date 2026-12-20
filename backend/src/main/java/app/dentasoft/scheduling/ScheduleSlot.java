package app.dentasoft.scheduling;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A slot of a practitioner's weekly schedule (M06-T03, ADR 0040), in the clinic's wall-clock time.
 *
 * @param endTime not included
 * @param validFrom the first day it applies
 * @param validTo the last day it applies, included; {@code null} with no end
 * @param version to send back with the next change
 */
public record ScheduleSlot(
        UUID id,
        UUID practitionerRoleId,
        DayOfWeek dayOfWeek,
        LocalTime startTime,
        LocalTime endTime,
        LocalDate validFrom,
        @Nullable LocalDate validTo,
        long version) {}
