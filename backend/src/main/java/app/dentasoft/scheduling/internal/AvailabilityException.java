package app.dentasoft.scheduling.internal;

import org.springframework.web.ErrorResponseException;

/** Schedules, blocks or the search refuse a request, for the reason in {@link #problem()}. */
public class AvailabilityException extends ErrorResponseException {

    private final AvailabilityProblem problem;

    AvailabilityException(AvailabilityProblem problem) {
        super(problem.status(), null);
        this.problem = problem;
    }

    public AvailabilityProblem problem() {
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
