package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.AvailableSlot;
import app.dentasoft.scheduling.SlotBand;
import app.dentasoft.scheduling.internal.SlotSearch;
import app.dentasoft.scheduling.internal.SlotSearch.SlotCriteria;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The search of free slots (M06-T03, ADR 0040). It guides, but reserves nothing: giving the appointment ({@code POST
 * /api/v1/clinic/appointments}) checks again and answers 409 ({@code appointment-practitioner-busy} or {@code
 * appointment-room-busy}) if someone took the slot meanwhile. Giving an appointment does not check schedules nor blocks.
 * Authorization lives in {@link SlotSearch}.
 */
@RestController
@RequestMapping(AvailableSlotsController.PATH)
class AvailableSlotsController {

    static final String PATH = "/api/v1/clinic/available-slots";

    private final SlotSearch search;

    AvailableSlotsController(SlotSearch search) {
        this.search = search;
    }

    /**
     * One page of the free slots, by start and then by practitioner, with the total. Only slots really free: inside the
     * practitioner's schedule and the clinic's opening hours, on the clinic's grid ({@code slotStepMinutes}), not in the
     * past, and overlapping no appointment that keeps its slot (special cases included; cancelled and missed ones do
     * not count) nor any block.
     *
     * @param from the first day (ISO 8601 date), in the clinic's calendar
     * @param to the last day, included: at most 31 days counting both
     * @param durationMinutes from 5 to 720
     * @param practitionerRoleId only this practitioner; missing for every active one
     * @param locationId a room that must be free too
     * @param band {@code MORNING} or {@code AFTERNOON}, split at the clinic's {@code afternoonStartsAt}; never with
     *     {@code fromTime} or {@code toTime}
     * @param fromTime the earliest start, as {@code HH:mm} of the clinic's wall clock
     * @param toTime the latest end, as {@code HH:mm}; after {@code fromTime}
     * @param page from 0
     * @param size from 1 to 100; more is a 400
     */
    @GetMapping
    PagedModel<AvailableSlot> searchAvailableSlots(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam int durationMinutes,
            @RequestParam(required = false) @Nullable UUID practitionerRoleId,
            @RequestParam(required = false) @Nullable UUID locationId,
            @RequestParam(required = false) @Nullable SlotBand band,
            @RequestParam(required = false) @DateTimeFormat(pattern = "HH:mm", fallbackPatterns = "HH:mm:ss") @Nullable
                    LocalTime fromTime,
            @RequestParam(required = false) @DateTimeFormat(pattern = "HH:mm", fallbackPatterns = "HH:mm:ss") @Nullable
                    LocalTime toTime,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return new PagedModel<>(search.search(
                new SlotCriteria(from, to, durationMinutes, practitionerRoleId, locationId, band, fromTime, toTime),
                page,
                size));
    }
}
