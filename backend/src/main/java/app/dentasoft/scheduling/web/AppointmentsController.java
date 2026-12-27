package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.AppointmentCount;
import app.dentasoft.scheduling.AppointmentDetails;
import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.AppointmentStatusEntry;
import app.dentasoft.scheduling.AppointmentSummary;
import app.dentasoft.scheduling.SpecialCaseMark;
import app.dentasoft.scheduling.VisitType;
import app.dentasoft.scheduling.internal.AppointmentFilter;
import app.dentasoft.scheduling.internal.Appointments;
import app.dentasoft.scheduling.internal.Booked;
import app.dentasoft.scheduling.internal.SpecialCaseMarks;
import app.dentasoft.shared.ApiSecurity;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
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
import org.springframework.web.bind.annotation.RequestHeader;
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
    private final SpecialCaseMarks marks;

    AppointmentsController(Appointments appointments, SpecialCaseMarks marks) {
        this.appointments = appointments;
        this.marks = marks;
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

    /** Why the appointment is a special case, who marked it, by name, and when. An ordinary one is a 404. */
    @GetMapping("/{id}/special-case")
    SpecialCaseMark getAppointmentSpecialCase(@PathVariable UUID id) {
        return marks.get(id);
    }

    /** Every status the appointment has had, oldest first. */
    @GetMapping("/{id}/status-history")
    List<AppointmentStatusEntry> getAppointmentStatusHistory(@PathVariable UUID id) {
        return appointments.statusHistory(id);
    }

    /**
     * Gives an appointment. Repeating the request with the same {@code Idempotency-Key} and content gives no other: it
     * answers with the first one as it is now and {@code Idempotent-Replayed: true} (ADR 0042). The same key with other
     * content is a 422.
     *
     * @param idempotencyKey a UUID for each form opened, and a new one when its content changes
     */
    @PostMapping
    ResponseEntity<AppointmentDetails> createAppointment(
            // Checked by the service, after the roles: a missing key is a 400 like an invalid one.
            @Parameter(required = true, schema = @Schema(type = "string", format = "uuid"))
                    @RequestHeader(name = ApiSecurity.IDEMPOTENCY_KEY_HEADER, required = false)
                    @Nullable
                    String idempotencyKey,
            @Valid @RequestBody AppointmentRequest body,
            HttpServletRequest request) {
        Booked booked = appointments.book(idempotencyKey, body.toBooking());
        // Relative, with the context path: never built from the request's Host header.
        URI uri = URI.create(request.getContextPath() + PATH + "/" + booked.id());
        AppointmentDetails created = booked.created();
        if (created != null) {
            return ResponseEntity.created(uri).body(created);
        }
        // Here, outside the transaction that found it: the read is recorded once it has returned (ADR 0012).
        AppointmentDetails current = appointments.get(booked.id());
        return ResponseEntity.created(uri)
                .header(ApiSecurity.IDEMPOTENT_REPLAYED_HEADER, "true")
                .body(current);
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
