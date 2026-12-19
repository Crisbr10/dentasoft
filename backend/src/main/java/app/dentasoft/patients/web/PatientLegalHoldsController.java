package app.dentasoft.patients.web;

import app.dentasoft.patients.internal.LegalHolds;
import app.dentasoft.patients.internal.LegalHolds.LegalHoldDetails;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The legal holds of a patient (M04-T08, ADR 0039): only {@code ADMIN_CLINICA}, as decided in {@link LegalHolds}. A
 * blocked patient that is not destroyed yet still has them, so a hold can stop a destruction.
 *
 * <p>The method names are the operation ids of the OpenAPI document.
 */
@RestController
@RequestMapping(PatientsController.PATH + "/{patientId}/legal-holds")
class PatientLegalHoldsController {

    private final LegalHolds holds;

    PatientLegalHoldsController(LegalHolds holds) {
        this.holds = holds;
    }

    /** Every hold of the patient, active or released, oldest first. */
    @GetMapping
    List<LegalHoldDetails> listLegalHolds(@PathVariable UUID patientId) {
        return holds.list(patientId);
    }

    /** While the hold is active, the patient is neither blocked nor destroyed. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    LegalHoldDetails placeLegalHold(@PathVariable UUID patientId, @Valid @RequestBody LegalHoldRequest body) {
        return holds.place(patientId, body.reason(), body.note());
    }

    /** 409 if it was already released. */
    @PostMapping("/{holdId}/release")
    LegalHoldDetails releaseLegalHold(@PathVariable UUID patientId, @PathVariable UUID holdId) {
        return holds.release(patientId, holdId);
    }
}
