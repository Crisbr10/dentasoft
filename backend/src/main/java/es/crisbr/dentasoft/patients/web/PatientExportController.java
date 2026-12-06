package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.internal.PatientExports;
import es.crisbr.dentasoft.patients.internal.PatientExports.PatientExport;
import es.crisbr.dentasoft.patients.internal.PatientExports.PatientExportDocument;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A patient's data export for the right of access (M04-T05, ADR 0029): who may generate it, and its single audit entry,
 * are decided in {@link PatientExports}. The format is documented in {@code docs/operaciones/exportacion-datos-paciente.md}.
 *
 * <p>The method names are the operation ids of the OpenAPI document.
 */
@RestController
@RequestMapping(PatientsController.PATH + "/{patientId}")
class PatientExportController {

    private final PatientExports exports;

    PatientExportController(PatientExports exports) {
        this.exports = exports;
    }

    /**
     * Every piece of data the clinic stores about the patient, deactivated or not, as a JSON file to download. It is
     * built in memory for this response and never stored, nor cached.
     */
    @GetMapping(path = "/export", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PatientExportDocument> exportPatient(@PathVariable UUID patientId) {
        PatientExport export = exports.export(patientId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore())
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(fileName(export.recordNumber()))
                                .build()
                                .toString())
                .body(export.document());
    }

    /** By the record number only, never by the patient's name: file names end up in places nobody audits. */
    static String fileName(long recordNumber) {
        return "paciente-" + recordNumber + ".json";
    }
}
