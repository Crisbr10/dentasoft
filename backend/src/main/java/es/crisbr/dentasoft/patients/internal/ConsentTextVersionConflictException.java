package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** Another version of the same text was published at the same time: 409. Publishing again gives the next number. */
public class ConsentTextVersionConflictException extends ErrorResponseException {

    ConsentTextVersionConflictException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.consent-text-version-conflict.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.consent-text-version-conflict.detail";
    }
}
