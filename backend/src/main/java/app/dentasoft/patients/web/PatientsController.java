package app.dentasoft.patients.web;

import app.dentasoft.patients.internal.Patients;
import app.dentasoft.patients.internal.Patients.PatientDetails;
import app.dentasoft.patients.internal.Patients.PatientDuplicate;
import app.dentasoft.patients.internal.Patients.PatientPendingAppointments;
import app.dentasoft.patients.internal.Patients.PatientSummary;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The active clinic's patients (M04-T02). Searches and duplicate checks are {@code POST}s, so their terms never travel
 * in a URL; only the page, its size and the order do. Who may do what, and which data each role gets back, is decided
 * in {@link Patients}. The clinical data is in {@link PatientClinicalController}.
 *
 * <p>Patients are never deleted, only deactivated (ADR 0029). Only {@code ADMIN_CLINICA} sees deactivated patients:
 * for every other role, every route of a deactivated patient is a 404.
 *
 * <p>The method names are the operation ids of the OpenAPI document: unique names keep the generated client's
 * functions of other controllers from being renumbered.
 */
@RestController
@RequestMapping(PatientsController.PATH)
class PatientsController {

    static final String PATH = "/api/v1/clinic/patients";

    private final Patients patients;

    PatientsController(Patients patients) {
        this.patients = patients;
    }

    @PostMapping
    ResponseEntity<PatientDetails> createPatient(@Valid @RequestBody PatientRequest body, HttpServletRequest request) {
        PatientDetails patient = patients.create(body.toData());
        // Relative, with the context path: never built from the request's Host header.
        URI uri = URI.create(request.getContextPath() + PATH + "/" + patient.id());
        return ResponseEntity.created(uri).body(patient);
    }

    @PutMapping("/{id}")
    PatientDetails updatePatient(@PathVariable UUID id, @Valid @RequestBody UpdatePatientRequest body) {
        return patients.update(id, body.toData(), body.version());
    }

    /**
     * The administrative data, for every member of the clinic. A deactivated patient only for {@code ADMIN_CLINICA},
     * with when and why they were deactivated.
     */
    @GetMapping("/{id}")
    PatientDetails getPatient(@PathVariable UUID id) {
        return patients.get(id);
    }

    /**
     * The appointments that the patient's deactivation cancels, the ones that refuse it and the ones nobody closed:
     * only when they are. For whoever deactivates: {@code ADMIN_CLINICA} and {@code RECEPCION}.
     */
    @GetMapping("/{id}/pending-appointments")
    PatientPendingAppointments getPatientPendingAppointments(@PathVariable UUID id) {
        return patients.pendingAppointments(id);
    }

    /**
     * Deactivates the patient, with a reason from a closed list, and cancels their appointments to come: {@code
     * ADMIN_CLINICA} and {@code RECEPCION}. Nothing else changes: contacts, clinical data and consents stay as they
     * were. 409, changing nothing, if an appointment is under way or the ones to come are not the ones of the request;
     * and if an administrator deactivates a deactivated patient, who for anyone else is not found.
     */
    @PostMapping("/{id}/deactivation")
    ResponseEntity<Void> deactivatePatient(@PathVariable UUID id, @Valid @RequestBody PatientDeactivationRequest body) {
        patients.deactivate(id, body.reason(), body.seen());
        // No body: the user who deactivated the patient may no longer be allowed to see them.
        return ResponseEntity.noContent().build();
    }

    /**
     * Puts a deactivated patient back in use, exactly as they were, with a reason from a closed list: only {@code
     * ADMIN_CLINICA}. 409 if the patient is in use.
     */
    @PostMapping("/{id}/reactivation")
    PatientDetails reactivatePatient(@PathVariable UUID id, @Valid @RequestBody PatientReactivationRequest body) {
        return patients.reactivate(id, body.reason());
    }

    /**
     * At most 100 patients a page. Only the patients in use, unless {@code ADMIN_CLINICA} asks for the deactivated
     * ones with {@code status}; anyone else who asks gets a 403.
     */
    @PostMapping("/search")
    PagedModel<PatientSummary> searchPatients(
            @Valid @RequestBody PatientSearchRequest body,
            @PageableDefault(
                            sort = {"familyName", "givenName"},
                            direction = Sort.Direction.ASC)
                    Pageable pageable) {
        return new PagedModel<>(patients.search(body.toSearch(), pageable));
    }

    /** Possible duplicates of a patient about to be admitted: a warning, never a reason to refuse the admission. */
    @PostMapping("/duplicates")
    List<PatientDuplicate> findPatientDuplicates(@Valid @RequestBody DuplicateCheckRequest body) {
        return patients.duplicates(body.toQuery());
    }
}
