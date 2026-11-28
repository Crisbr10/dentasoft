package es.crisbr.dentasoft.tenancy;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * The treatment room chosen for something new does not exist in the active clinic, or is no longer active: 409, like
 * {@code PractitionerUnavailableException}. Says which of the two neither to the client nor to whoever catches it, so
 * another clinic's ids reveal nothing.
 */
public class LocationUnavailableException extends ErrorResponseException {

    public LocationUnavailableException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.location-unavailable.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.location-unavailable.detail";
    }
}
