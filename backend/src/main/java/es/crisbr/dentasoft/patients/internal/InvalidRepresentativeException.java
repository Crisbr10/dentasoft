package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The representative is not a guardian in use of the same patient and clinic: 400. The response does not say which. */
public class InvalidRepresentativeException extends ErrorResponseException {

    InvalidRepresentativeException() {
        super(HttpStatus.BAD_REQUEST, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.invalid-representative.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.invalid-representative.detail";
    }
}
