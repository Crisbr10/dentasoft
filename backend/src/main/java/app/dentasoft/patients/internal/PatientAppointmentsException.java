package app.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The patient's appointments refuse their deactivation or their cancellation (M04-T10, ADR 0043): 409, saying nothing about any of them. */
public class PatientAppointmentsException extends ErrorResponseException {

    /** The codes are part of the API: they name the messages and the stable type of the conflict. */
    enum Problem {
        /** The patient is in the waiting room or being attended. */
        UNDER_WAY("patient-appointment-under-way"),
        /** They are not the ones the user was warned of: the client warns again. */
        CHANGED("patient-appointments-changed");

        private final String code;

        Problem(String code) {
            this.code = code;
        }
    }

    private final Problem problem;

    PatientAppointmentsException(Problem problem) {
        super(HttpStatus.CONFLICT, null);
        this.problem = problem;
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail." + problem.code + ".title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail." + problem.code + ".detail";
    }
}
