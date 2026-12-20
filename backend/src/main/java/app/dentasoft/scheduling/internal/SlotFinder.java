package app.dentasoft.scheduling.internal;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Finds the free slots of an agenda in memory (M06-T03, ADR 0040), from what the search read in a few queries: the
 * practitioners' schedules, the clinic's opening hours and the intervals already taken. No database, no clock: the
 * caller passes the current instant.
 *
 * <p>Schedules and opening hours are wall-clock times of the clinic; a slot is a pair of instants. A day's available
 * time is the union of the practitioner's slots valid that day, intersected with the union of the opening slots and
 * with the requested window, in wall-clock time; its bounds then become instants:
 *
 * <ul>
 *   <li>A bound in the hour that does not exist (spring forward) is the instant of the change: the clock jumps from
 *       02:00 to 03:00, so 02:30 becomes 03:00.
 *   <li>A bound in the hour that happens twice (fall back) is its first occurrence when the time starts and its last one
 *       when it ends: the available time is as long as the wall clock shows.
 * </ul>
 *
 * <p>Candidates start at multiples of the step in minutes from the local midnight, and move in real time: every
 * allowed step divides an hour and offsets change by whole hours, so they stay on the grid across a change. None starts
 * in the hour that does not exist; in the hour that happens twice there are two, one per offset. A slot lasts {@code
 * duration} of real time, also across a change. It is free when it overlaps no taken interval of its practitioner, of
 * the whole clinic or, when a room was asked for, of that room; intervals exclude their end, so a slot may start when
 * an appointment ends.
 */
final class SlotFinder {

    private SlotFinder() {}

    /**
     * Every free slot, by start and then by practitioner.
     *
     * @param busyByPractitioner what each practitioner already has: appointments and their own blocks
     * @param busyEverywhere what takes every practitioner: clinic blocks and, when a room was asked for, its
     *     appointments and blocks
     */
    static List<FreeSlot> find(
            Query query,
            List<OpeningRange> openingHours,
            Map<UUID, List<ScheduleRange>> schedules,
            Map<UUID, List<Interval>> busyByPractitioner,
            List<Interval> busyEverywhere) {
        List<FreeSlot> found = new ArrayList<>();
        for (Map.Entry<UUID, List<ScheduleRange>> practitioner : schedules.entrySet()) {
            List<Interval> busy =
                    merged(concat(busyByPractitioner.getOrDefault(practitioner.getKey(), List.of()), busyEverywhere));
            findFor(query, openingHours, practitioner.getKey(), practitioner.getValue(), busy, found);
        }
        found.sort(Comparator.comparing(FreeSlot::startsAt).thenComparing(FreeSlot::practitionerRoleId));
        return found;
    }

    private static void findFor(
            Query query,
            List<OpeningRange> openingHours,
            UUID practitioner,
            List<ScheduleRange> schedule,
            List<Interval> busy,
            List<FreeSlot> found) {
        Duration step = Duration.ofMinutes(query.stepMinutes());
        int next = 0;
        for (LocalDate day = query.from(); !day.isAfter(query.to()); day = day.plusDays(1)) {
            // In instants and merged: around the hour that happens twice, a slot ending at its last occurrence and the
            // next one starting at its first overlap in real time, and the walk below never goes back in time.
            LocalDate today = day;
            List<Interval> ranges = merged(available(today, query, openingHours, schedule).stream()
                    .map(range -> new Interval(
                            startInstant(today, range.start(), query.zone()),
                            endInstant(today, range.end(), query.zone())))
                    .filter(range -> range.start().isBefore(range.end()))
                    .toList());
            for (Interval range : ranges) {
                Instant end = range.end();
                Instant candidate = firstOnGrid(range.start(), query);
                for (; !candidate.plus(query.duration()).isAfter(end); candidate = candidate.plus(step)) {
                    if (candidate.isBefore(query.now())) {
                        continue;
                    }
                    Instant slotEnd = candidate.plus(query.duration());
                    while (next < busy.size() && !busy.get(next).end().isAfter(candidate)) {
                        next++;
                    }
                    if (next < busy.size() && busy.get(next).start().isBefore(slotEnd)) {
                        continue;
                    }
                    found.add(new FreeSlot(candidate, slotEnd, practitioner));
                }
            }
        }
    }

    /** The day's available wall-clock time: schedule ∩ opening hours ∩ window, merged and in order. */
    private static List<LocalRange> available(
            LocalDate day, Query query, List<OpeningRange> openingHours, List<ScheduleRange> schedule) {
        DayOfWeek weekday = day.getDayOfWeek();
        List<LocalRange> working = mergedLocal(schedule.stream()
                .filter(slot -> slot.dayOfWeek() == weekday && slot.isValidOn(day))
                .map(slot -> new LocalRange(slot.start(), slot.end()))
                .toList());
        List<LocalRange> open = mergedLocal(openingHours.stream()
                .filter(slot -> slot.dayOfWeek() == weekday)
                .map(slot -> new LocalRange(slot.opening(), slot.closing()))
                .toList());
        List<LocalRange> result = new ArrayList<>();
        for (LocalRange work : working) {
            for (LocalRange opening : open) {
                LocalTime start = latest(work.start(), opening.start(), query.windowStart());
                LocalTime end = earliest(work.end(), opening.end(), query.windowEnd());
                if (start.isBefore(end)) {
                    result.add(new LocalRange(start, end));
                }
            }
        }
        return result;
    }

    /** The first instant at or after {@code start} whose wall-clock time is a multiple of the step from midnight. */
    private static Instant firstOnGrid(Instant start, Query query) {
        ZonedDateTime local = start.atZone(query.zone());
        long seconds = local.toLocalTime().toSecondOfDay();
        long stepSeconds = query.stepMinutes() * 60L;
        long onGrid = (seconds + stepSeconds - 1) / stepSeconds * stepSeconds;
        return start.plusSeconds(onGrid - seconds);
    }

    /** A start in wall-clock time: in a gap, the change; in an overlap, the first occurrence. */
    static Instant startInstant(LocalDate day, LocalTime time, ZoneId zone) {
        LocalDateTime local = day.atTime(time);
        ZoneOffsetTransition change = zone.getRules().getTransition(local);
        if (change == null) {
            return local.atZone(zone).toInstant();
        }
        return change.isGap() ? change.getInstant() : local.toInstant(change.getOffsetBefore());
    }

    /** An end in wall-clock time: in a gap, the change; in an overlap, the last occurrence. */
    static Instant endInstant(LocalDate day, LocalTime time, ZoneId zone) {
        LocalDateTime local = day.atTime(time);
        ZoneOffsetTransition change = zone.getRules().getTransition(local);
        if (change == null) {
            return local.atZone(zone).toInstant();
        }
        return change.isGap() ? change.getInstant() : local.toInstant(change.getOffsetAfter());
    }

    private static List<Interval> concat(List<Interval> first, List<Interval> second) {
        List<Interval> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    /** Sorted and without overlaps, so one forward pass finds what a slot clashes with. */
    private static List<Interval> merged(List<Interval> intervals) {
        List<Interval> sorted =
                intervals.stream().sorted(Comparator.comparing(Interval::start)).toList();
        List<Interval> result = new ArrayList<>();
        for (Interval interval : sorted) {
            Interval last = result.isEmpty() ? null : result.getLast();
            if (last != null && !interval.start().isAfter(last.end())) {
                if (interval.end().isAfter(last.end())) {
                    result.set(result.size() - 1, new Interval(last.start(), interval.end()));
                }
            } else {
                result.add(interval);
            }
        }
        return result;
    }

    /** Contiguous slots become one, so a slot may span two schedule slots that meet. */
    private static List<LocalRange> mergedLocal(List<LocalRange> ranges) {
        List<LocalRange> sorted =
                ranges.stream().sorted(Comparator.comparing(LocalRange::start)).toList();
        List<LocalRange> result = new ArrayList<>();
        for (LocalRange range : sorted) {
            LocalRange last = result.isEmpty() ? null : result.getLast();
            if (last != null && !range.start().isAfter(last.end())) {
                if (range.end().isAfter(last.end())) {
                    result.set(result.size() - 1, new LocalRange(last.start(), range.end()));
                }
            } else {
                result.add(range);
            }
        }
        return result;
    }

    private static LocalTime latest(LocalTime a, LocalTime b, @Nullable LocalTime c) {
        LocalTime max = a.isAfter(b) ? a : b;
        return c != null && c.isAfter(max) ? c : max;
    }

    private static LocalTime earliest(LocalTime a, LocalTime b, @Nullable LocalTime c) {
        LocalTime min = a.isBefore(b) ? a : b;
        return c != null && c.isBefore(min) ? c : min;
    }

    /**
     * What to look for.
     *
     * @param from the first day, in the clinic's calendar
     * @param to the last day, included
     * @param windowStart the earliest wall-clock start of a slot; {@code null} for none
     * @param windowEnd the latest wall-clock end of a slot; {@code null} for none
     * @param stepMinutes a divisor of 60
     * @param now no slot starts before it
     */
    record Query(
            ZoneId zone,
            LocalDate from,
            LocalDate to,
            @Nullable LocalTime windowStart,
            @Nullable LocalTime windowEnd,
            Duration duration,
            int stepMinutes,
            Instant now) {

        Query {
            Objects.requireNonNull(zone, "zone");
            if (stepMinutes <= 0 || 60 % stepMinutes != 0) {
                throw new IllegalArgumentException("The step must divide an hour");
            }
            if (duration.isNegative() || duration.isZero()) {
                throw new IllegalArgumentException("The duration must be positive");
            }
        }
    }

    /** An opening slot of the clinic, in wall-clock time; the closing time is not included. */
    record OpeningRange(DayOfWeek dayOfWeek, LocalTime opening, LocalTime closing) {}

    /** A slot of a practitioner's schedule, in wall-clock time, valid between two days, both included. */
    record ScheduleRange(
            DayOfWeek dayOfWeek,
            LocalTime start,
            LocalTime end,
            LocalDate validFrom,
            @Nullable LocalDate validTo) {

        boolean isValidOn(LocalDate day) {
            return !day.isBefore(validFrom) && (validTo == null || !day.isAfter(validTo));
        }
    }

    /** A taken interval, whose end is not included. */
    record Interval(Instant start, Instant end) {}

    /** A free slot of a practitioner, whose end is not included. */
    record FreeSlot(Instant startsAt, Instant endsAt, UUID practitionerRoleId) {}

    private record LocalRange(LocalTime start, LocalTime end) {}
}
