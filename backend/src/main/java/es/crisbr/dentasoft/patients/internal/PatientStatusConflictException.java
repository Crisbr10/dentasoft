package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The patient already has the status asked for (deactivating a deactivated patient…): 409. */
public class PatientStatusConflictException extends ErrorResponseException {

    private final boolean deactivated;

    /** @param deactivated whether the patient is already deactivated; otherwise, already in use */
    PatientStatusConflictException(boolean deactivated) {
        super(HttpStatus.CONFLICT, null);
        this.deactivated = deactivated;
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.patient-status-conflict.title";
    }

    @Override
    public String getDetailMessageCode() {
        return deactivated
                ? "problemDetail.patient-status-conflict.already-deactivated"
                : "problemDetail.patient-status-conflict.already-active";
    }
}
