package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** A consent is not granted while the patient's date of birth is unknown: 409. Whether they are under 14, and need a representative, cannot be told. */
public class BirthDateRequiredException extends ErrorResponseException {

    BirthDateRequiredException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.birth-date-required.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.birth-date-required.detail";
    }
}
