package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.AppointmentCount;
import app.dentasoft.scheduling.AppointmentDetails;
import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.AppointmentStatusEntry;
import app.dentasoft.scheduling.AppointmentSummary;
import app.dentasoft.scheduling.VisitType;
import app.dentasoft.scheduling.internal.AppointmentFilter;
import app.dentasoft.scheduling.internal.Appointments;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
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
 * The active clinic's appointments (M06-T02). An overlap is a 409 whose type says whether marking the appointment as a
 * special case allows it ({@code appointment-practitioner-busy}) or nothing does ({@code appointment-room-busy}).
 * Authorization lives in {@link Appointments}.
 *
 * <p>The generated client names its functions after these methods and numbers the repeated ones, so a plain {@code list}
 * here would rename those of other controllers.
 */
@RestController
@RequestMapping(AppointmentsController.PATH)
class AppointmentsController {

    static final String PATH = "/api/v1/clinic/appointments";

    private final Appointments appointments;

    AppointmentsController(Appointments appointments) {
        this.appointments = appointments;
    }

    /**
     * One page of the appointments that match every filter given, by default in the order they start.
     *
     * @param from only those that start at this instant or later (ISO 8601)
     * @param to only those that start before this instant (ISO 8601)
     */
    @GetMapping
    PagedModel<AppointmentSummary> listAppointments(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable Instant to,
            @RequestParam(required = false) @Nullable UUID practitionerRoleId,
            @RequestParam(required = false) @Nullable UUID locationId,
            @RequestParam(required = false) @Nullable UUID patientId,
            @RequestParam(required = false) @Nullable AppointmentStatus status,
            @RequestParam(required = false) @Nullable VisitType visitType,
            @PageableDefault(sort = "startsAt", direction = Sort.Direction.ASC) Pageable pageable) {
        return new PagedModel<>(appointments.list(
                new AppointmentFilter(from, to, practitionerRoleId, locationId, patientId, status, visitType),
                pageable));
    }

    /**
     * How many appointments start in a period, by visit type and status, without personal data. A combination without
     * any is left out.
     *
     * @param from those that start at this instant or later (ISO 8601)
     * @param to those that start before this instant (ISO 8601)
     */
    @GetMapping("/counts")
    List<AppointmentCount> countAppointments(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return appointments.counts(from, to);
    }

    @GetMapping("/{id}")
    AppointmentDetails getAppointment(@PathVariable UUID id) {
        return appointments.get(id);
    }

    /** Every status the appointment has had, oldest first. */
    @GetMapping("/{id}/status-history")
    List<AppointmentStatusEntry> getAppointmentStatusHistory(@PathVariable UUID id) {
        return appointments.statusHistory(id);
    }

    @PostMapping
    ResponseEntity<AppointmentDetails> createAppointment(
            @Valid @RequestBody AppointmentRequest body, HttpServletRequest request) {
        AppointmentDetails appointment = appointments.book(body.toBooking());
        // Relative, with the context path: never built from the request's Host header.
        URI uri = URI.create(request.getContextPath() + PATH + "/" + appointment.id());
        return ResponseEntity.created(uri).body(appointment);
    }

    /** Gives the appointment another time, practitioner or room. */
    @PostMapping("/{id}/move")
    AppointmentDetails moveAppointment(@PathVariable UUID id, @Valid @RequestBody AppointmentMoveRequest body) {
        return appointments.move(id, body.version(), body.toSlot());
    }

    /** Gives the appointment a room, another one or none; it stays a special case if it was. */
    @PutMapping("/{id}/location")
    AppointmentDetails assignAppointmentRoom(
            @PathVariable UUID id, @Valid @RequestBody AppointmentLocationRequest body) {
        return appointments.assignRoom(id, body.version(), body.locationId());
    }

    /** Changes the status; {@code CANCELLED} cancels the appointment. A change that is not allowed is a 409. */
    @PostMapping("/{id}/status")
    AppointmentDetails changeAppointmentStatus(
            @PathVariable UUID id, @Valid @RequestBody AppointmentStatusRequest body) {
        return appointments.changeStatus(
                id, body.version(), body.status(), SpecialCaseRequest.reasonOf(body.specialCase()));
    }
}
