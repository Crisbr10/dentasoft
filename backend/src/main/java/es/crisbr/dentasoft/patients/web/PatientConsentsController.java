package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.internal.Consents;
import es.crisbr.dentasoft.patients.internal.Consents.ConsentRecordDetails;
import es.crisbr.dentasoft.patients.internal.Consents.PatientConsents;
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
 * The consents of the active clinic's patients to be contacted (M04-T04, ADR 0028). Who may do what is decided in
 * {@link Consents}: every clinic role reads and revokes; {@code FACTURACION} does not grant.
 *
 * <p>The method names are the operation ids of the OpenAPI document.
 */
@RestController
@RequestMapping(PatientsController.PATH + "/{patientId}/consents")
class PatientConsentsController {

    private final Consents consents;

    PatientConsentsController(Consents consents) {
        this.consents = consents;
    }

    /** The current state of every purpose and channel: without any record, "no". */
    @GetMapping
    PatientConsents getPatientConsents(@PathVariable UUID patientId) {
        return consents.getConsents(patientId);
    }

    /** Every grant and revocation, oldest first. */
    @GetMapping("/history")
    List<ConsentRecordDetails> getPatientConsentHistory(@PathVariable UUID patientId) {
        return consents.getHistory(patientId);
    }

    /** Records a grant: it never replaces an earlier record. */
    @PostMapping("/grants")
    @ResponseStatus(HttpStatus.CREATED)
    ConsentRecordDetails grantConsent(@PathVariable UUID patientId, @Valid @RequestBody ConsentGrantRequest body) {
        return consents.grant(patientId, body.toData());
    }

    /** Records a revocation, which counts at once: it never replaces an earlier record. */
    @PostMapping("/revocations")
    @ResponseStatus(HttpStatus.CREATED)
    ConsentRecordDetails revokeConsent(
            @PathVariable UUID patientId, @Valid @RequestBody ConsentRevocationRequest body) {
        return consents.revoke(patientId, body.toData());
    }
}
