package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.internal.Patients;
import es.crisbr.dentasoft.patients.internal.Patients.PatientClinicalDetails;
import es.crisbr.dentasoft.patients.internal.Patients.PatientDetails;
import es.crisbr.dentasoft.patients.internal.Patients.PatientDuplicate;
import es.crisbr.dentasoft.patients.internal.Patients.PatientSummary;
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
 * in {@link Patients}.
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

    /** The administrative data, for every member of the clinic. */
    @GetMapping("/{id}")
    PatientDetails getPatient(@PathVariable UUID id) {
        return patients.get(id);
    }

    /** The medical history and the allergies, only for {@code ODONTOLOGO} and {@code HIGIENISTA}. */
    @GetMapping("/{id}/clinical")
    PatientClinicalDetails getPatientClinicalData(@PathVariable UUID id) {
        return patients.getClinical(id);
    }

    /** At most 100 patients a page. */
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
