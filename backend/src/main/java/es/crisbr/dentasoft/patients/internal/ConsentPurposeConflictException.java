package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** Someone else changed whether the clinic offers the same purpose at the same time: 409. Sending the choice again applies it. */
public class ConsentPurposeConflictException extends ErrorResponseException {

    ConsentPurposeConflictException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.consent-purpose-conflict.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.consent-purpose-conflict.detail";
    }
}
