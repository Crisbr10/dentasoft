package app.dentasoft.scheduling.internal;

import app.dentasoft.identity.ActivePractitioners;
import app.dentasoft.identity.PractitionerSummary;
import app.dentasoft.scheduling.AvailableSlot;
import app.dentasoft.scheduling.BlockScope;
import app.dentasoft.scheduling.SlotBand;
import app.dentasoft.scheduling.internal.BusyIntervals.Taken;
import app.dentasoft.scheduling.internal.SlotFinder.FreeSlot;
import app.dentasoft.scheduling.internal.SlotFinder.Interval;
import app.dentasoft.scheduling.internal.SlotFinder.OpeningRange;
import app.dentasoft.scheduling.internal.SlotFinder.Query;
import app.dentasoft.scheduling.internal.SlotFinder.ScheduleRange;
import app.dentasoft.scheduling.persistence.PractitionerSchedule;
import app.dentasoft.scheduling.persistence.PractitionerScheduleRepository;
import app.dentasoft.tenancy.ActiveLocations;
import app.dentasoft.tenancy.ClinicAgendaSettings;
import app.dentasoft.tenancy.ClinicAgendaSettings.Settings;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The search of free slots (M06-T03, ADR 0040), for whoever works with the agenda. A slot is free when the
 * practitioner's schedule and the clinic's opening hours cover it, it starts on the clinic's grid and not in the past,
 * and nothing takes it: no appointment that keeps its slot (special cases too, so the search never offers an overlap),
 * no block of the practitioner or of the clinic and, when a room was asked for, no appointment nor block of that room.
 *
 * <p>It reads the schedules, the settings and everything taken in the period in a few queries, one of them for all the
 * appointments and blocks ({@link BusyIntervals}), and computes the rest in memory ({@link SlotFinder}). The period is
 * at most {@value #MAX_DAYS} days, so the work has a ceiling.
 *
 * <p>It reserves nothing: giving the appointment checks again, and answers 409 if someone took the slot meanwhile.
 */
@Service
@PreAuthorize(PractitionerSchedules.AGENDA)
public class SlotSearch {

    /** The longest period a search covers, both ends included. */
    public static final int MAX_DAYS = 31;

    /** The largest page of slots. */
    public static final int MAX_PAGE_SIZE = 100;

    /** As the longest appointment the database allows (V027). */
    static final Duration MAX_DURATION = Duration.ofHours(12);

    static final Duration MIN_DURATION = Duration.ofMinutes(5);

    private final ClinicAgendaSettings clinic;
    private final ActivePractitioners practitioners;
    private final ActiveLocations locations;
    private final PractitionerScheduleRepository schedules;
    private final BusyIntervals busy;

    SlotSearch(
            ClinicAgendaSettings clinic,
            ActivePractitioners practitioners,
            ActiveLocations locations,
            PractitionerScheduleRepository schedules,
            BusyIntervals busy) {
        this.clinic = clinic;
        this.practitioners = practitioners;
        this.locations = locations;
        this.schedules = schedules;
        this.busy = busy;
    }

    /**
     * One page of the free slots, by start and then by practitioner, with the total.
     *
     * @throws AvailabilityException if the period, the duration, the time range or the page are not valid
     */
    @Transactional(readOnly = true)
    public Page<AvailableSlot> search(SlotCriteria criteria, int page, int size) {
        validate(criteria, page, size);
        Set<UUID> candidates = practitioners.list().stream()
                .map(PractitionerSummary::id)
                .filter(id -> criteria.practitionerRoleId() == null || id.equals(criteria.practitionerRoleId()))
                .collect(Collectors.toSet());
        UUID room = criteria.locationId();
        PageRequest pageable = PageRequest.of(page, size);
        if (candidates.isEmpty()
                || (room != null && locations.activeAmong(Set.of(room)).isEmpty())) {
            return new PageImpl<>(List.of(), pageable, 0);
        }

        Map<UUID, List<ScheduleRange>> working = new LinkedHashMap<>();
        for (PractitionerSchedule slot : schedules.findAllValidBetween(criteria.from(), criteria.to())) {
            if (candidates.contains(slot.getPractitionerRoleId())) {
                working.computeIfAbsent(slot.getPractitionerRoleId(), id -> new ArrayList<>())
                        .add(new ScheduleRange(
                                slot.getDayOfWeek(),
                                slot.getStartTime(),
                                slot.getEndTime(),
                                slot.getValidFrom(),
                                slot.getValidTo()));
            }
        }
        if (working.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, 0);
        }
        Settings settings = clinic.current();
        ZoneId zone = settings.zone();

        Instant from = SlotFinder.startInstant(criteria.from(), LocalTime.MIDNIGHT, zone);
        Instant to = SlotFinder.startInstant(criteria.to().plusDays(1), LocalTime.MIDNIGHT, zone);
        Map<UUID, List<Interval>> byPractitioner = new HashMap<>();
        List<Interval> everywhere = new ArrayList<>();
        for (Taken taken : busy.between(from, to, working.keySet(), room)) {
            Interval interval = new Interval(taken.startsAt(), taken.endsAt());
            boolean ofRoom = room != null && room.equals(taken.locationId());
            if (taken.blockScope() == BlockScope.CLINIC || (ofRoom && taken.blockScope() != BlockScope.PRACTITIONER)) {
                everywhere.add(interval);
            }
            if (taken.blockScope() != BlockScope.CLINIC && taken.practitionerRoleId() != null) {
                byPractitioner
                        .computeIfAbsent(taken.practitionerRoleId(), id -> new ArrayList<>())
                        .add(interval);
            }
        }

        Query query = new Query(
                zone,
                criteria.from(),
                criteria.to(),
                windowStart(criteria, settings),
                windowEnd(criteria, settings),
                Duration.ofMinutes(criteria.durationMinutes()),
                settings.slotStepMinutes(),
                Instant.now().truncatedTo(ChronoUnit.SECONDS));
        List<OpeningRange> opening = settings.openingHours().stream()
                .map(slot -> new OpeningRange(slot.dayOfWeek(), slot.openingTime(), slot.closingTime()))
                .toList();
        List<FreeSlot> free = SlotFinder.find(query, opening, working, byPractitioner, everywhere);

        int first = (int) Math.min(pageable.getOffset(), free.size());
        int last = Math.min(first + size, free.size());
        List<AvailableSlot> content = free.subList(first, last).stream()
                .map(slot -> new AvailableSlot(
                        slot.startsAt().atZone(zone).toOffsetDateTime(),
                        slot.endsAt().atZone(zone).toOffsetDateTime(),
                        slot.practitionerRoleId(),
                        room))
                .toList();
        return new PageImpl<>(content, pageable, free.size());
    }

    private static void validate(SlotCriteria criteria, int page, int size) {
        if (criteria.to().isBefore(criteria.from())
                || ChronoUnit.DAYS.between(criteria.from(), criteria.to()) >= MAX_DAYS) {
            throw new AvailabilityException(AvailabilityProblem.INVALID_PERIOD);
        }
        Duration duration = Duration.ofMinutes(criteria.durationMinutes());
        if (duration.compareTo(MIN_DURATION) < 0 || duration.compareTo(MAX_DURATION) > 0) {
            throw new AvailabilityException(AvailabilityProblem.INVALID_DURATION);
        }
        boolean hours = criteria.fromTime() != null || criteria.toTime() != null;
        if ((criteria.band() != null && hours)
                || (criteria.fromTime() != null
                        && criteria.toTime() != null
                        && !criteria.fromTime().isBefore(criteria.toTime()))) {
            throw new AvailabilityException(AvailabilityProblem.INVALID_TIME_RANGE);
        }
        if (page < 0 || page > MAX_PAGE_NUMBER || size < 1 || size > MAX_PAGE_SIZE) {
            throw new AvailabilityException(AvailabilityProblem.INVALID_PAGE);
        }
    }

    /** Far beyond any real search, as the other lists ({@code PageLimits}). */
    private static final int MAX_PAGE_NUMBER = 100_000;

    private static @Nullable LocalTime windowStart(SlotCriteria criteria, Settings settings) {
        if (criteria.band() == SlotBand.AFTERNOON) {
            return settings.afternoonStartsAt();
        }
        return criteria.fromTime() == null ? null : criteria.fromTime().truncatedTo(ChronoUnit.MINUTES);
    }

    private static @Nullable LocalTime windowEnd(SlotCriteria criteria, Settings settings) {
        if (criteria.band() == SlotBand.MORNING) {
            return settings.afternoonStartsAt();
        }
        return criteria.toTime() == null ? null : criteria.toTime().truncatedTo(ChronoUnit.MINUTES);
    }

    /**
     * What to look for.
     *
     * @param from the first day, in the clinic's calendar
     * @param to the last day, included, at most {@value #MAX_DAYS} days after {@code from} counting both
     * @param practitionerRoleId only this practitioner; {@code null} for every active one
     * @param locationId a room that must be free too; {@code null} for none
     * @param band morning or afternoon; never with {@code fromTime} or {@code toTime}
     * @param fromTime the earliest wall-clock start
     * @param toTime the latest wall-clock end
     */
    public record SlotCriteria(
            LocalDate from,
            LocalDate to,
            int durationMinutes,
            @Nullable UUID practitionerRoleId,
            @Nullable UUID locationId,
            @Nullable SlotBand band,
            @Nullable LocalTime fromTime,
            @Nullable LocalTime toTime) {}
}
