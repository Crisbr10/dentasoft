package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.ScheduleSlot;
import app.dentasoft.scheduling.internal.PractitionerSchedules;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The practitioners' weekly schedules (M06-T03, ADR 0040): slots of a day of the week in the clinic's wall-clock time,
 * valid between two dates. A slot outside the clinic's opening hours is a 400; one that overlaps another of the same
 * practitioner and day while both are valid, a 409 {@code schedule-overlap}. Authorization lives in {@link
 * PractitionerSchedules}.
 */
@RestController
@RequestMapping(PractitionerSchedulesController.PATH)
class PractitionerSchedulesController {

    static final String PATH = "/api/v1/clinic/practitioner-schedules";

    private final PractitionerSchedules schedules;

    PractitionerSchedulesController(PractitionerSchedules schedules) {
        this.schedules = schedules;
    }

    /**
     * The slots of a practitioner, or of every practitioner, by practitioner, day and time.
     *
     * @param practitionerRoleId only those of this practitioner
     */
    @GetMapping
    List<ScheduleSlot> listPractitionerSchedules(@RequestParam(required = false) @Nullable UUID practitionerRoleId) {
        return schedules.list(practitionerRoleId);
    }

    @PostMapping
    ResponseEntity<ScheduleSlot> createPractitionerSchedule(
            @Valid @RequestBody PractitionerScheduleRequest body, HttpServletRequest request) {
        ScheduleSlot slot = schedules.add(body.practitionerRoleId(), body.dayOfWeek(), body.toTimes());
        // Relative, with the context path: never built from the request's Host header.
        URI uri = URI.create(request.getContextPath() + PATH + "/" + slot.id());
        return ResponseEntity.created(uri).body(slot);
    }

    @PutMapping("/{id}")
    ScheduleSlot changePractitionerSchedule(
            @PathVariable UUID id, @Valid @RequestBody PractitionerScheduleChangeRequest body) {
        return schedules.change(id, body.toTimes(), body.version());
    }

    /** Takes the slot out of the schedule. */
    @PostMapping("/{id}/removal")
    ResponseEntity<Void> removePractitionerSchedule(@PathVariable UUID id, @Valid @RequestBody RemovalRequest body) {
        schedules.remove(id, body.version());
        return ResponseEntity.noContent().build();
    }
}
