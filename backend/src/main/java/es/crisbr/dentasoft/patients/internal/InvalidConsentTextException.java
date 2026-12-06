package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The legal text is not one of the active clinic's texts for the consent's purpose: 400. Another clinic's text is not found either. */
public class InvalidConsentTextException extends ErrorResponseException {

    InvalidConsentTextException() {
        super(HttpStatus.BAD_REQUEST, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.invalid-consent-text.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.invalid-consent-text.detail";
    }
}
