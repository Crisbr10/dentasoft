package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * A new patient has the document of a deactivated patient of the clinic: 409. The answer says nothing about that
 * patient, who only {@code ADMIN_CLINICA} sees: an administrator reactivates them instead.
 */
public class DeactivatedPatientExistsException extends ErrorResponseException {

    DeactivatedPatientExistsException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.deactivated-patient-exists.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.deactivated-patient-exists.detail";
    }
}
