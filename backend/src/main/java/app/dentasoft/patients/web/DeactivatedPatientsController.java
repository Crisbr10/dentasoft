package app.dentasoft.patients.web;

import app.dentasoft.patients.internal.DeactivatedPatientsAppointments;
import app.dentasoft.patients.internal.DeactivatedPatientsAppointments.DeactivatedPatientSummary;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The active clinic's deactivated patients with appointments to come, for {@code ADMIN_CLINICA} (M04-T10, ADR 0043). The
 * method names are the operation ids of the OpenAPI document, as in {@link PatientsController}.
 */
@RestController
@RequestMapping(PatientsController.PATH)
class DeactivatedPatientsController {

    private final DeactivatedPatientsAppointments patients;

    DeactivatedPatientsController(DeactivatedPatientsAppointments patients) {
        this.patients = patients;
    }

    /** Only how many: no name nor identifier. */
    @GetMapping("/deactivated-with-appointments/count")
    DeactivatedPatientsCount countDeactivatedPatientsWithAppointments() {
        return new DeactivatedPatientsCount(patients.count());
    }

    /** One page of them, by name. */
    @GetMapping("/deactivated-with-appointments")
    PagedModel<DeactivatedPatientSummary> listDeactivatedPatientsWithAppointments(
            @PageableDefault(
                            sort = {"familyName", "givenName"},
                            direction = Sort.Direction.ASC)
                    Pageable pageable) {
        return new PagedModel<>(patients.list(pageable));
    }

    /** Cancels the appointments to come of a deactivated patient, the ones the user was shown and no other. */
    @PostMapping("/{id}/pending-appointments/cancellation")
    ResponseEntity<Void> cancelDeactivatedPatientAppointments(
            @PathVariable UUID id, @Valid @RequestBody AppointmentsCancellationRequest body) {
        patients.cancel(id, body.seen());
        return ResponseEntity.noContent().build();
    }

    record DeactivatedPatientsCount(long total) {}
}
