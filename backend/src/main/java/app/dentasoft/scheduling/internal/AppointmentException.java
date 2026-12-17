package app.dentasoft.scheduling.internal;

import org.springframework.web.ErrorResponseException;

/**
 * The agenda refuses a request, for the reason in {@link #problem()}. It carries nothing about any appointment: neither
 * the one that was in the way nor the database's error, whose detail has its practitioner, room and time.
 */
public class AppointmentException extends ErrorResponseException {

    private final AppointmentProblem problem;

    AppointmentException(AppointmentProblem problem) {
        super(problem.status(), null);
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
