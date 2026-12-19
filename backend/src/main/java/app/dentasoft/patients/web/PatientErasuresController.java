package app.dentasoft.patients.web;

import app.dentasoft.patients.internal.PatientErasures;
import app.dentasoft.patients.internal.PatientErasures.BlockedPatient;
import app.dentasoft.patients.internal.PatientErasures.ErasureCandidate;
import app.dentasoft.patients.internal.PatientErasures.ErasureRecord;
import app.dentasoft.patients.internal.PatientExports;
import app.dentasoft.patients.internal.PatientExports.PatientExport;
import app.dentasoft.patients.internal.PatientExports.PatientExportDocument;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The erasure of the active clinic's patients whose retention period has expired (M04-T08, ADR 0039): only {@code
 * ADMIN_CLINICA}, as decided in {@link PatientErasures}, and always on an explicit confirmation. The legal export of a
 * blocked patient is decided, and audited, in {@link PatientExports}.
 *
 * <p>The method names are the operation ids of the OpenAPI document.
 */
@RestController
@RequestMapping(PatientErasuresController.PATH)
class PatientErasuresController {

    static final String PATH = "/api/v1/clinic/patient-erasures";

    private final PatientErasures erasures;
    private final PatientExports exports;

    PatientErasuresController(PatientErasures erasures, PatientExports exports) {
        this.erasures = erasures;
        this.exports = exports;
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

    /**
     * Every piece of data of a blocked patient, not destroyed yet, as a JSON file to download: the document of the
     * normal export, for a claim, a proceeding or a request of an authority, whose reason is mandatory. The normal
     * export and every other route keep answering 404 for a blocked patient. It is built in memory for this response
     * and never stored, nor cached.
     */
    @PostMapping(path = "/{patientId}/legal-export", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PatientExportDocument> exportBlockedPatient(
            @PathVariable UUID patientId, @Valid @RequestBody LegalExportRequest body) {
        PatientExport export = exports.exportBlocked(patientId, body.reason());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore())
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(PatientExportController.fileName(export.recordNumber()))
                                .build()
                                .toString())
                .body(export.document());
    }
}
