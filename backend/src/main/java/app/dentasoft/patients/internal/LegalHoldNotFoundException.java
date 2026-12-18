package app.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The patient has no legal hold with that id: 404. */
public class LegalHoldNotFoundException extends ErrorResponseException {

    LegalHoldNotFoundException() {
        super(HttpStatus.NOT_FOUND, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.legal-hold-not-found.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.legal-hold-not-found.detail";
    }
}
