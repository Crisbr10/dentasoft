package app.dentasoft.tenancy.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.tenancy.SetupCheck;
import app.dentasoft.tenancy.SetupStep;
import app.dentasoft.tenancy.internal.ClinicSetup.State;
import app.dentasoft.tenancy.internal.ClinicSetup.StepState;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.CannotCreateTransactionException;

/** What happens without a database connection; a query that fails is in {@code ClinicSetupApiTests}. */
class ClinicSetupTests {

    private final List<SetupStep> asked = new ArrayList<>();

    /** Each check would wait for a connection on its own, one after the other. */
    @Test
    void withoutAConnectionTheRemainingStepsAreNotAsked() {
        ClinicSetup setup = new ClinicSetup(Arrays.stream(SetupStep.values())
                .map(step -> check(step, () -> {
                    if (step.ordinal() == 1) {
                        throw new CannotCreateTransactionException("no connection");
                    }
                    return true;
                }))
                .toList());

        assertThat(setup.steps())
                .extracting(StepState::state)
                .containsExactly(State.DONE, State.UNKNOWN, State.UNKNOWN, State.UNKNOWN, State.UNKNOWN);
        assertThat(asked).containsExactly(SetupStep.values()[0], SetupStep.values()[1]);
    }

    private SetupCheck check(SetupStep step, BooleanSupplier done) {
        return new SetupCheck() {
            @Override
            public SetupStep step() {
                return step;
            }

            @Override
            public boolean done() {
                asked.add(step);
                return done.getAsBoolean();
            }
        };
    }
}
