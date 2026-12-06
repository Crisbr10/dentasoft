package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** A patient under 14 does not consent on their own (LOPDGDD art. 7): 409 unless a guardian consents on their behalf. */
public class RepresentativeRequiredException extends ErrorResponseException {

    RepresentativeRequiredException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.representative-required.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.representative-required.detail";
    }
}
