package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The active clinic has no patient with that id: 404. Another clinic's patients are not found either. */
public class PatientNotFoundException extends ErrorResponseException {

    PatientNotFoundException() {
        super(HttpStatus.NOT_FOUND, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.patient-not-found.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.patient-not-found.detail";
    }
}
