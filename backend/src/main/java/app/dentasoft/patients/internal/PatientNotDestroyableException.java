package app.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * A blocked patient asked to be destroyed cannot be yet (M04-T08): the clinic's blocking period has not ended, the
 * clinic has not set it, or the patient has an active legal hold. Nobody is destroyed: 409.
 */
public class PatientNotDestroyableException extends ErrorResponseException {

    PatientNotDestroyableException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.patient-not-destroyable.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.patient-not-destroyable.detail";
    }
}
