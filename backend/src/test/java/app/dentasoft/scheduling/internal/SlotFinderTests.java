package app.dentasoft.scheduling.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import app.dentasoft.scheduling.internal.SlotFinder.FreeSlot;
import app.dentasoft.scheduling.internal.SlotFinder.Interval;
import app.dentasoft.scheduling.internal.SlotFinder.OpeningRange;
import app.dentasoft.scheduling.internal.SlotFinder.Query;
import app.dentasoft.scheduling.internal.SlotFinder.ScheduleRange;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The free slots, computed in memory (M06-T03, ADR 0040), including the days the clock changes in Madrid. */
class SlotFinderTests {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final UUID PRACTITIONER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER = UUID.fromString("00000000-0000-4000-8000-000000000002");

    /** A Monday without clock changes. */
    private static final LocalDate MONDAY = LocalDate.of(2030, 3, 4);

    /** The last Sunday of March 2030: at 02:00 the clock jumps to 03:00 (+01:00 to +02:00). */
    private static final LocalDate SPRING = LocalDate.of(2030, 3, 31);

    /** The last Sunday of October 2030: at 03:00 the clock goes back to 02:00 (+02:00 to +01:00). */
    private static final LocalDate AUTUMN = LocalDate.of(2030, 10, 27);

    private static final Instant LONG_AGO = Instant.parse("2000-01-01T00:00:00Z");

    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("HH:mmxxx");

    @Test
    void slotsStartOnTheGridInsideTheScheduleAndTheOpeningHours() {
        List<FreeSlot> slots =
                find(query(MONDAY, 30, 15), open(MONDAY, "09:00", "14:00"), schedule(MONDAY, "08:00", "11:00"));

        assertThat(starts(slots))
                .containsExactly(
                        "09:00+01:00",
                        "09:15+01:00",
                        "09:30+01:00",
                        "09:45+01:00",
                        "10:00+01:00",
                        "10:15+01:00",
                        "10:30+01:00");
        assertThat(slots.getFirst().endsAt()).isEqualTo(Instant.parse("2030-03-04T08:30:00Z"));
    }

    @Test
    void theGridCountsFromMidnightWhateverTheScheduleStarts() {
        List<FreeSlot> slots =
                find(query(MONDAY, 30, 20), open(MONDAY, "09:00", "14:00"), schedule(MONDAY, "09:05", "10:30"));

        assertThat(starts(slots)).containsExactly("09:20+01:00", "09:40+01:00", "10:00+01:00");
    }

    @Test
    void takenIntervalsLeaveNoOverlappingSlotButAllowOneRightAfter() {
        // 09:00 UTC is 10:00 in Madrid: taken from 10:00 to 10:30.
        Map<UUID, List<Interval>> busy = Map.of(PRACTITIONER, List.of(utc(MONDAY, "09:00", "09:30")));

        List<FreeSlot> slots = SlotFinder.find(
                query(MONDAY, 30, 10),
                open(MONDAY, "09:00", "11:00"),
                schedule(MONDAY, "09:00", "11:00"),
                busy,
                List.of());

        assertThat(starts(slots))
                .containsExactly("09:00+01:00", "09:10+01:00", "09:20+01:00", "09:30+01:00", "10:30+01:00");
    }

    @Test
    void whatTakesEveryoneTakesEachPractitioner() {
        Map<UUID, List<ScheduleRange>> schedules = new LinkedHashMap<>();
        schedules.put(PRACTITIONER, List.of(range(DayOfWeek.MONDAY, "09:00", "11:00", MONDAY, null)));
        schedules.put(OTHER, List.of(range(DayOfWeek.MONDAY, "09:00", "11:00", MONDAY, null)));

        List<FreeSlot> slots = SlotFinder.find(
                query(MONDAY, 60, 60),
                open(MONDAY, "09:00", "11:00"),
                schedules,
                Map.of(OTHER, List.of(utc(MONDAY, "09:00", "10:00"))),
                List.of(utc(MONDAY, "08:00", "09:00")));

        assertThat(slots)
                .containsExactly(new FreeSlot(at("2030-03-04T09:00:00Z"), at("2030-03-04T10:00:00Z"), PRACTITIONER));
    }

    @Test
    void neverInThePast() {
        Query query =
                new Query(MADRID, MONDAY, MONDAY, null, null, Duration.ofMinutes(30), 15, at("2030-03-04T09:07:00Z"));

        List<FreeSlot> slots = find(query, open(MONDAY, "09:00", "11:00"), schedule(MONDAY, "09:00", "11:00"));

        assertThat(starts(slots)).containsExactly("10:15+01:00", "10:30+01:00");
    }

    @Test
    void contiguousScheduleSlotsJoinButAGapInTheOpeningHoursSplits() {
        Map<UUID, List<ScheduleRange>> schedules = Map.of(
                PRACTITIONER,
                List.of(
                        range(DayOfWeek.MONDAY, "09:00", "10:00", MONDAY, null),
                        range(DayOfWeek.MONDAY, "10:00", "11:00", MONDAY, null),
                        range(DayOfWeek.MONDAY, "16:00", "18:00", MONDAY, null)));
        List<OpeningRange> opening = List.of(
                new OpeningRange(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(14, 0)),
                new OpeningRange(DayOfWeek.MONDAY, LocalTime.of(16, 30), LocalTime.of(18, 0)));

        List<FreeSlot> slots = SlotFinder.find(query(MONDAY, 120, 60), opening, schedules, Map.of(), List.of());

        assertThat(starts(slots)).containsExactly("09:00+01:00");
    }

    @Test
    void aSlotIsOnlyValidOnTheDaysOfItsValidity() {
        Query week = new Query(MADRID, MONDAY, MONDAY.plusWeeks(2), null, null, Duration.ofMinutes(60), 60, LONG_AGO);

        List<FreeSlot> slots = SlotFinder.find(
                week,
                open(MONDAY, "09:00", "10:00"),
                Map.of(
                        PRACTITIONER,
                        List.of(range(DayOfWeek.MONDAY, "09:00", "10:00", MONDAY.plusWeeks(1), MONDAY.plusWeeks(1)))),
                Map.of(),
                List.of());

        assertThat(slots).extracting(FreeSlot::startsAt).containsExactly(at("2030-03-11T08:00:00Z"));
    }

    @Test
    void theWholeSlotFitsInTheWindow() {
        Query morning =
                new Query(MADRID, MONDAY, MONDAY, null, LocalTime.of(10, 0), Duration.ofMinutes(30), 30, LONG_AGO);
        Query afternoon =
                new Query(MADRID, MONDAY, MONDAY, LocalTime.of(10, 0), null, Duration.ofMinutes(30), 30, LONG_AGO);

        assertThat(starts(find(morning, open(MONDAY, "09:00", "11:00"), schedule(MONDAY, "09:00", "11:00"))))
                .containsExactly("09:00+01:00", "09:30+01:00");
        assertThat(starts(find(afternoon, open(MONDAY, "09:00", "11:00"), schedule(MONDAY, "09:00", "11:00"))))
                .containsExactly("10:00+01:00", "10:30+01:00");
    }

    @Test
    void nothingLongerThanTheAvailableTime() {
        assertThat(find(query(MONDAY, 90, 15), open(MONDAY, "09:00", "10:00"), schedule(MONDAY, "09:00", "10:00")))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 7, 45, 90})
    void theStepDividesAnHour(int step) {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () -> new Query(MADRID, MONDAY, MONDAY, null, null, Duration.ofMinutes(30), step, LONG_AGO));
    }

    @Nested
    class WhenTheClockJumpsForward {

        /** 01:00 to 04:00 on the wall clock is two real hours: there is no slot from 02:00 to 03:00. */
        @Test
        void noSlotStartsInTheHourThatDoesNotExist() {
            List<FreeSlot> slots =
                    find(query(SPRING, 30, 30), open(SPRING, "00:00", "06:00"), schedule(SPRING, "01:00", "04:00"));

            assertThat(starts(slots)).containsExactly("01:00+01:00", "01:30+01:00", "03:00+02:00", "03:30+02:00");
        }

        /** 01:30 to 03:00 on the wall clock: thirty real minutes. */
        @Test
        void aSlotThatCrossesTheChangeLastsItsRealMinutes() {
            List<FreeSlot> slots =
                    find(query(SPRING, 30, 30), open(SPRING, "00:00", "06:00"), schedule(SPRING, "01:30", "03:00"));

            assertThat(slots).singleElement().satisfies(slot -> {
                assertThat(slot.startsAt()).isEqualTo(at("2030-03-31T00:30:00Z"));
                assertThat(slot.endsAt()).isEqualTo(at("2030-03-31T01:00:00Z"));
                assertThat(local(slot.endsAt())).isEqualTo("03:00+02:00");
            });
        }

        /** 02:30 does not exist: the schedule starts when the clock jumps, at 03:00. */
        @Test
        void aBoundInTheMissingHourIsTheChange() {
            assertThat(SlotFinder.startInstant(SPRING, LocalTime.of(2, 30), MADRID))
                    .isEqualTo(at("2030-03-31T01:00:00Z"));
            assertThat(SlotFinder.endInstant(SPRING, LocalTime.of(2, 30), MADRID))
                    .isEqualTo(at("2030-03-31T01:00:00Z"));

            List<FreeSlot> slots =
                    find(query(SPRING, 30, 30), open(SPRING, "00:00", "06:00"), schedule(SPRING, "02:30", "04:00"));

            assertThat(starts(slots)).containsExactly("03:00+02:00", "03:30+02:00");
        }
    }

    @Nested
    class WhenTheClockGoesBack {

        /** 01:00 to 04:00 on the wall clock is four real hours: 02:00 and 02:30 come twice, one per offset. */
        @Test
        void theRepeatedHourHasTwoSlotsForEachTime() {
            List<FreeSlot> slots =
                    find(query(AUTUMN, 30, 30), open(AUTUMN, "00:00", "06:00"), schedule(AUTUMN, "01:00", "04:00"));

            assertThat(starts(slots))
                    .containsExactly(
                            "01:00+02:00",
                            "01:30+02:00",
                            "02:00+02:00",
                            "02:30+02:00",
                            "02:00+01:00",
                            "02:30+01:00",
                            "03:00+01:00",
                            "03:30+01:00");
        }

        /** A schedule ending at 02:30 works until the clock shows 02:30 for the last time. */
        @Test
        void aStartInTheRepeatedHourIsItsFirstOccurrenceAndAnEndItsLast() {
            assertThat(SlotFinder.startInstant(AUTUMN, LocalTime.of(2, 30), MADRID))
                    .isEqualTo(at("2030-10-27T00:30:00Z"));
            assertThat(SlotFinder.endInstant(AUTUMN, LocalTime.of(2, 30), MADRID))
                    .isEqualTo(at("2030-10-27T01:30:00Z"));

            List<FreeSlot> slots =
                    find(query(AUTUMN, 60, 60), open(AUTUMN, "00:00", "06:00"), schedule(AUTUMN, "00:00", "02:30"));

            // 00:00, 01:00, 02:00 (+02:00), and 02:00 (+01:00) would end at 03:00 (+01:00), after 02:30 (+01:00).
            assertThat(starts(slots)).containsExactly("00:00+02:00", "01:00+02:00", "02:00+02:00");
        }

        /**
         * 00:00 to 02:20 ends at the last 02:20 and 02:40 to 04:00 starts at the first 02:40, twenty real minutes
         * earlier: the two overlap in real time. No instant is offered twice, and an appointment there still counts.
         */
        @Test
        void twoSlotsAroundTheRepeatedHourOfferEachInstantOnceAndRespectAppointments() {
            Map<UUID, List<ScheduleRange>> schedules = Map.of(
                    PRACTITIONER,
                    List.of(
                            range(DayOfWeek.SUNDAY, "00:00", "02:20", AUTUMN, AUTUMN),
                            range(DayOfWeek.SUNDAY, "02:40", "04:00", AUTUMN, AUTUMN)));
            Map<UUID, List<Interval>> busy =
                    Map.of(PRACTITIONER, List.of(new Interval(at("2030-10-27T00:45:00Z"), at("2030-10-27T01:00:00Z"))));

            List<FreeSlot> slots =
                    SlotFinder.find(query(AUTUMN, 15, 15), open(AUTUMN, "00:00", "06:00"), schedules, busy, List.of());

            assertThat(slots)
                    .extracting(FreeSlot::startsAt)
                    .doesNotHaveDuplicates()
                    .isSorted();
            assertThat(slots)
                    .noneMatch(slot -> slot.startsAt().isBefore(at("2030-10-27T01:00:00Z"))
                            && slot.endsAt().isAfter(at("2030-10-27T00:45:00Z")));
        }

        /** An appointment from 02:30 (+02:00) to 02:30 (+01:00) takes the whole real hour in between. */
        @Test
        void anAppointmentThatCrossesTheChangeTakesItsRealTime() {
            Map<UUID, List<Interval>> busy =
                    Map.of(PRACTITIONER, List.of(new Interval(at("2030-10-27T00:30:00Z"), at("2030-10-27T01:30:00Z"))));

            List<FreeSlot> slots = SlotFinder.find(
                    query(AUTUMN, 30, 30),
                    open(AUTUMN, "00:00", "06:00"),
                    schedule(AUTUMN, "02:00", "04:00"),
                    busy,
                    List.of());

            assertThat(starts(slots)).containsExactly("02:00+02:00", "02:30+01:00", "03:00+01:00", "03:30+01:00");
        }
    }

    private static List<FreeSlot> find(
            Query query, List<OpeningRange> opening, Map<UUID, List<ScheduleRange>> schedules) {
        return SlotFinder.find(query, opening, schedules, Map.of(), List.of());
    }

    private static Query query(LocalDate day, int minutes, int step) {
        return new Query(MADRID, day, day, null, null, Duration.ofMinutes(minutes), step, LONG_AGO);
    }

    private static List<OpeningRange> open(LocalDate day, String opening, String closing) {
        return List.of(new OpeningRange(day.getDayOfWeek(), LocalTime.parse(opening), LocalTime.parse(closing)));
    }

    private static Map<UUID, List<ScheduleRange>> schedule(LocalDate day, String start, String end) {
        return Map.of(PRACTITIONER, List.of(range(day.getDayOfWeek(), start, end, day, day)));
    }

    private static ScheduleRange range(
            DayOfWeek day, String start, String end, LocalDate from, @Nullable LocalDate to) {
        return new ScheduleRange(day, LocalTime.parse(start), LocalTime.parse(end), from, to);
    }

    private static Interval utc(LocalDate day, String start, String end) {
        return new Interval(at(day + "T" + start + ":00Z"), at(day + "T" + end + ":00Z"));
    }

    private static Instant at(String instant) {
        return Instant.parse(instant);
    }

    private static String local(Instant instant) {
        return instant.atZone(MADRID).format(LOCAL);
    }

    private static List<String> starts(List<FreeSlot> slots) {
        return slots.stream().map(slot -> local(slot.startsAt())).toList();
    }
}
