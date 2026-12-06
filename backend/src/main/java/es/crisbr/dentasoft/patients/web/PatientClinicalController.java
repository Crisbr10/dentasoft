package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.internal.ClinicalRecords;
import es.crisbr.dentasoft.patients.internal.ClinicalRecords.AllergyDetails;
import es.crisbr.dentasoft.patients.internal.ClinicalRecords.ClinicalHistory;
import es.crisbr.dentasoft.patients.internal.ClinicalRecords.MedicalHistoryDetails;
import es.crisbr.dentasoft.patients.internal.ClinicalRecords.PatientClinicalDetails;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The clinical data of the active clinic's patients (M04-T03): medical history, allergies and the history of their
 * changes. Only {@code ODONTOLOGO} and {@code HIGIENISTA}, as decided in {@link ClinicalRecords}.
 *
 * <p>The method names are the operation ids of the OpenAPI document.
 */
@RestController
@RequestMapping(PatientsController.PATH + "/{patientId}")
class PatientClinicalController {

    private final ClinicalRecords records;

    PatientClinicalController(ClinicalRecords records) {
        this.records = records;
    }

    /** The allergy status, the medical history and the allergies in use. */
    @GetMapping("/clinical")
    PatientClinicalDetails getPatientClinicalData(@PathVariable UUID patientId) {
        return records.getClinical(patientId);
    }

    /** Every version of the medical history and the allergies, withdrawn ones included, oldest first. */
    @GetMapping("/clinical/history")
    ClinicalHistory getPatientClinicalHistory(@PathVariable UUID patientId) {
        return records.getHistory(patientId);
    }

    /** Records the medical history, or replaces it: without {@code version} the first time, with it afterwards. */
    @PutMapping("/medical-history")
    MedicalHistoryDetails saveMedicalHistory(
            @PathVariable UUID patientId, @Valid @RequestBody MedicalHistoryRequest body) {
        return records.saveMedicalHistory(patientId, body.toData(), body.version());
    }

    /** A practitioner checked that the patient has no known allergies; 409 if they have allergies in use. */
    @PostMapping("/medical-history/no-known-allergies")
    MedicalHistoryDetails confirmNoKnownAllergies(@PathVariable UUID patientId) {
        return records.confirmNoKnownAllergies(patientId);
    }

    @PostMapping("/allergies")
    ResponseEntity<AllergyDetails> addAllergy(
            @PathVariable UUID patientId, @Valid @RequestBody AllergyRequest body, HttpServletRequest request) {
        AllergyDetails allergy = records.addAllergy(patientId, body.toData());
        // Relative, with the context path: never built from the request's Host header.
        URI uri = URI.create(
                request.getContextPath() + PatientsController.PATH + "/" + patientId + "/allergies/" + allergy.id());
        return ResponseEntity.created(uri).body(allergy);
    }

    /** Changes the severity and the notes; never the substance. */
    @PutMapping("/allergies/{allergyId}")
    AllergyDetails updateAllergy(
            @PathVariable UUID patientId, @PathVariable UUID allergyId, @Valid @RequestBody UpdateAllergyRequest body) {
        return records.updateAllergy(patientId, allergyId, body.toChange(), body.version());
    }

    /** Withdraws the allergy with its reason: it is never deleted. */
    @PostMapping("/allergies/{allergyId}/withdrawal")
    ResponseEntity<Void> withdrawAllergy(
            @PathVariable UUID patientId,
            @PathVariable UUID allergyId,
            @Valid @RequestBody AllergyWithdrawalRequest body) {
        records.withdrawAllergy(patientId, allergyId, body.reason(), body.version());
        return ResponseEntity.noContent().build();
    }
}
