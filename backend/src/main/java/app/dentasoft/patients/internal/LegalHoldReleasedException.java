package app.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The legal hold was already released: 409. */
public class LegalHoldReleasedException extends ErrorResponseException {

    LegalHoldReleasedException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.legal-hold-released.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.legal-hold-released.detail";
    }
}
