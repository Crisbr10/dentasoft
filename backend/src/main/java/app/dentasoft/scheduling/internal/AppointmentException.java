package app.dentasoft.scheduling.internal;

import java.net.URI;
import org.springframework.web.ErrorResponseException;

/**
 * The agenda refuses a request, for the reason in {@link #problem()}. It carries nothing about any appointment: neither
 * the one that was in the way nor the database's error, whose detail has its practitioner, room and time.
 */
public class AppointmentException extends ErrorResponseException {

    private final AppointmentProblem problem;

    AppointmentException(AppointmentProblem problem) {
        super(problem.status(), null);
        if (problem == AppointmentProblem.IDEMPOTENCY_KEY_REUSED) {
            // Every 409 gets its type from its message code (GlobalExceptionHandler); a 422 does not.
            getBody().setType(URI.create("urn:dentasoft:problem:" + problem.code()));
        }
        this.problem = problem;
    }

    public AppointmentProblem problem() {
        return problem;
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail." + problem.code() + ".title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail." + problem.code() + ".detail";
    }
}
