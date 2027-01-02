package app.dentasoft.tenancy.internal;

import app.dentasoft.shared.Logging;
import app.dentasoft.tenancy.SetupCheck;
import app.dentasoft.tenancy.SetupStep;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the active clinic still needs before its first appointment (M00-T29), for the list of the home page: only whether
 * each step is done, never a name or how many. Always read from the clinic's data, so undoing something brings it back.
 */
@Service
public class ClinicSetup {

    private static final Logger log = LoggerFactory.getLogger(ClinicSetup.class);

    private final List<SetupCheck> checks;

    ClinicSetup(List<SetupCheck> checks) {
        this.checks =
                checks.stream().sorted(Comparator.comparing(SetupCheck::step)).toList();
    }

    /**
     * Every step in order. One that cannot be checked is {@link State#UNKNOWN}, never done, and does not stop the
     * others. Without a database connection the remaining ones are not asked: each would wait for one in turn. Never
     * inside a transaction: each check has its own (see {@link SetupCheck}).
     */
    @PreAuthorize(SetupCheck.ADMIN)
    @Transactional(propagation = Propagation.NEVER)
    public List<StepState> steps() {
        List<StepState> steps = new ArrayList<>();
        boolean connected = true;
        for (SetupCheck check : checks) {
            State state = State.UNKNOWN;
            if (connected) {
                try {
                    state = check.done() ? State.DONE : State.PENDING;
                } catch (RuntimeException failure) {
                    connected = !(failure instanceof CannotCreateTransactionException);
                    log.error("Could not check the setup step {}", check.step(), Logging.redacted(failure));
                }
            }
            steps.add(new StepState(check.step(), state));
        }
        return steps;
    }

    /** {@code UNKNOWN}: it could not be checked. */
    public enum State {
        DONE,
        PENDING,
        UNKNOWN
    }

    public record StepState(SetupStep step, State state) {}
}
