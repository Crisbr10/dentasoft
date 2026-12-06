package es.crisbr.dentasoft.tenancy.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * The clinic set a retention period below the platform's minimum: 400. Bean Validation refuses what is below 5 or above
 * 100; this, what is below a minimum the platform raised. The detail says the minimum, never the value sent.
 */
public class RetentionBelowMinimumException extends ErrorResponseException {

    private final int minimumYears;

    RetentionBelowMinimumException(int minimumYears) {
        super(HttpStatus.BAD_REQUEST, null);
        this.minimumYears = minimumYears;
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.retention-below-minimum.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.retention-below-minimum.detail";
    }

    @Override
    public Object[] getDetailMessageArguments() {
        return new Object[] {minimumYears};
    }
}
