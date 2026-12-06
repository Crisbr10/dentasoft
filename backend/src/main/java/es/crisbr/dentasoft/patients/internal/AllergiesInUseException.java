package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * "No known allergies" cannot be confirmed for a patient with allergies in use: 409. They are withdrawn first, each with
 * its reason. The response does not say which ones.
 */
public class AllergiesInUseException extends ErrorResponseException {

    AllergiesInUseException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.allergies-in-use.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.allergies-in-use.detail";
    }
}
