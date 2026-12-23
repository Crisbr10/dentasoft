package app.dentasoft.scheduling.internal;

import static app.dentasoft.scheduling.AppointmentStatus.ARRIVED;
import static app.dentasoft.scheduling.AppointmentStatus.NO_SHOW;
import static app.dentasoft.scheduling.AppointmentStatus.SCHEDULED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import app.dentasoft.scheduling.AppointmentStatus;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The rules of the agenda that need no database: changes of status, and the order of the locks (ADR 0038). */
class AppointmentTransitionsTests {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    /** Every allowed change, and so every other one refused. */
    @Test
    void onlyTheseChangesAreAllowed() {
        Set<String> allowed = new TreeSet<>();
        for (AppointmentStatus from : AppointmentStatus.values()) {
            for (AppointmentStatus to : AppointmentStatus.values()) {
                if (AppointmentTransitions.allows(from, to)) {
                    allowed.add(from + " " + to);
                }
            }
        }

        assertThat(allowed)
                .containsExactlyInAnyOrder(
                        "SCHEDULED CONFIRMED",
                        "SCHEDULED ARRIVED",
                        "SCHEDULED NO_SHOW",
                        "SCHEDULED CANCELLED",
                        "CONFIRMED ARRIVED",
                        "CONFIRMED NO_SHOW",
                        "CONFIRMED CANCELLED",
                        "ARRIVED IN_PROGRESS",
                        "ARRIVED CANCELLED",
                        "IN_PROGRESS FULFILLED",
                        "NO_SHOW ARRIVED");
    }

    @Test
    void theExactStartIsEnoughToBeMissing() {
        Instant start = Instant.parse("2030-03-04T10:00:00Z");

        assertThatCode(() -> AppointmentTransitions.require(SCHEDULED, NO_SHOW, start, start, MADRID))
                .doesNotThrowAnyException();
        assertProblem(SCHEDULED, NO_SHOW, start, start.minusNanos(1), AppointmentProblem.NOT_STARTED);
    }

    /** The day is the clinic's: 23:30 UTC is already the next day in Madrid. */
    @ParameterizedTest
    @CsvSource({
        "2030-03-04T10:00:00Z, 2030-03-04T22:59:59Z, true",
        "2030-03-04T10:00:00Z, 2030-03-04T23:00:00Z, false",
        "2030-03-04T23:30:00Z, 2030-03-05T10:00:00Z, true",
        "2030-07-04T10:00:00Z, 2030-07-04T22:00:00Z, false"
    })
    void aMissedAppointmentComesBackOnlyOnItsOwnDay(Instant start, Instant now, boolean sameDay) {
        if (sameDay) {
            assertThatCode(() -> AppointmentTransitions.require(NO_SHOW, ARRIVED, start, now, MADRID))
                    .doesNotThrowAnyException();
        } else {
            assertProblem(NO_SHOW, ARRIVED, start, now, AppointmentProblem.ANOTHER_DAY);
        }
    }

    /**
     * Whatever the order of the request, the locks are taken in one, its idempotency key's among them; a repeated id,
     * once.
     */
    @Test
    void theLocksAlwaysHaveTheSameOrder() {
        UUID clinic = UUID.randomUUID();
        for (int round = 0; round < 50; round++) {
            UUID one = UUID.randomUUID();
            UUID two = UUID.randomUUID();

            List<Long> keys = AgendaLocks.keys(clinic, List.of(one, two), List.of(two, one), List.of(one));

            assertThat(keys)
                    .hasSize(5)
                    .isSorted()
                    .isEqualTo(AgendaLocks.keys(clinic, List.of(two, one, two), List.of(one, two), List.of(one, one)));
            assertThat(AgendaLocks.keys(UUID.randomUUID(), List.of(one), List.of(), List.of(one)))
                    .doesNotContainAnyElementsOf(keys);
        }
    }

    private static void assertProblem(
            AppointmentStatus from, AppointmentStatus to, Instant start, Instant now, AppointmentProblem problem) {
        assertThatExceptionOfType(AppointmentException.class)
                .isThrownBy(() -> AppointmentTransitions.require(from, to, start, now, MADRID))
                .satisfies(error -> assertThat(error.problem()).isEqualTo(problem));
    }
}
