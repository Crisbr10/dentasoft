package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * The medical history or the allergy changed since the client read it, or someone created the medical history the
 * client was creating: 409. The client reloads it and tries again. The response carries no clinical data.
 */
public class ClinicalVersionConflictException extends ErrorResponseException {

    ClinicalVersionConflictException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.version-conflict.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.version-conflict.detail";
    }
}
