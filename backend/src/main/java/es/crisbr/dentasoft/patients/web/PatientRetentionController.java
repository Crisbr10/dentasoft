package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.internal.PatientRetentions;
import es.crisbr.dentasoft.patients.internal.PatientRetentions.PatientRetentionDetails;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The retention period of the active clinic's patients (M04-T05, ADR 0029): only {@code ADMIN_CLINICA}, as decided in
 * {@link PatientRetentions}, for deactivated patients too.
 *
 * <p>The method names are the operation ids of the OpenAPI document.
 */
@RestController
@RequestMapping(PatientsController.PATH + "/{patientId}")
class PatientRetentionController {

    private final PatientRetentions retentions;

    PatientRetentionController(PatientRetentions retentions) {
        this.retentions = retentions;
    }

    /** The patient's last care and the date from which their records could be deleted; nothing is deleted. */
    @GetMapping("/retention")
    PatientRetentionDetails getPatientRetention(@PathVariable UUID patientId) {
        return retentions.get(patientId);
    }
}
