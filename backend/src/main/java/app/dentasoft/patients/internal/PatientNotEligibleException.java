package app.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** A patient asked to be blocked is not eligible (M04-T08): their retention period has not expired, they have an active legal hold or an appointment still to come. Nothing is blocked: 409. */
public class PatientNotEligibleException extends ErrorResponseException {

    PatientNotEligibleException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.patient-not-eligible.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.patient-not-eligible.detail";
    }
}
