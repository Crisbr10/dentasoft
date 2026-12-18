package app.dentasoft.patients.web;

import app.dentasoft.patients.internal.PatientErasures;
import app.dentasoft.patients.internal.PatientErasures.BlockedPatient;
import app.dentasoft.patients.internal.PatientErasures.ErasureCandidate;
import app.dentasoft.patients.internal.PatientErasures.ErasureRecord;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The erasure of the active clinic's patients whose retention period has expired (M04-T08, ADR 0039): only {@code
 * ADMIN_CLINICA}, as decided in {@link PatientErasures}, and always on an explicit confirmation.
 *
 * <p>The method names are the operation ids of the OpenAPI document.
 */
@RestController
@RequestMapping(PatientErasuresController.PATH)
class PatientErasuresController {

    static final String PATH = "/api/v1/clinic/patient-erasures";

    private final PatientErasures erasures;

    PatientErasuresController(PatientErasures erasures) {
        this.erasures = erasures;
    }

    /** The patients that may be blocked today: retention expired, no active legal hold, no appointment to come. */
    @GetMapping("/candidates")
    List<ErasureCandidate> listErasureCandidates() {
        return erasures.candidates();
    }

    /**
     * Blocks the confirmed patients, all or none (409 if one is no longer eligible): they are deactivated and disappear
     * for the clinic until they are destroyed.
     */
    @PostMapping("/blocks")
    List<ErasureRecord> blockPatients(@Valid @RequestBody PatientErasureRequest body) {
        return erasures.block(body.patientIds());
    }

    /** The blocked patients not destroyed yet, with when each may be destroyed. */
    @GetMapping("/blocked")
    List<BlockedPatient> listBlockedPatients() {
        return erasures.blocked();
    }

    /**
     * Destroys the confirmed blocked patients, all or none (409 if one cannot be destroyed yet): their data goes, and
     * only their records stay.
     */
    @PostMapping("/destructions")
    List<ErasureRecord> destroyPatients(@Valid @RequestBody PatientErasureRequest body) {
        return erasures.destroy(body.patientIds());
    }
}
