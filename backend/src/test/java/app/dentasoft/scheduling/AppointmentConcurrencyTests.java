package app.dentasoft.scheduling;

import static app.dentasoft.scheduling.AgendaFixture.TEN;
import static app.dentasoft.scheduling.AgendaFixture.special;
import static app.dentasoft.scheduling.AgendaFixture.text;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * Two requests at once on the same agenda (ADR 0038): the advisory locks let only one through where the database alone
 * would let both, and never make two requests wait for each other.
 */
@IntegrationTest
@AutoConfigureMockMvc
class AppointmentConcurrencyTests {

    private static final int ROUNDS = 12;

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private WebApplicationContext context;

    private AgendaFixture agenda;

    @BeforeEach
    void seed() throws SQLException {
        agenda = new AgendaFixture(mvc, context);
        agenda.seed();
    }

    @AfterEach
    void deleteData() throws SQLException {
        agenda.delete();
    }

    /**
     * One marked and one not, at once and in different rooms: no constraint stops them. Either the marked one is first
     * and the other is refused, or the other is first and both are right.
     */
    @Test
    void anOrdinaryAppointmentNeverSlipsInNextToASpecialCase() throws Exception {
        int refused = 0;
        for (int round = 0; round < ROUNDS; round++) {
            Instant start = TEN.plus(Duration.ofDays(round));
            Map<String, Object> marked = special(agenda.booking(start));
            Map<String, Object> ordinary = with(agenda.booking(start), "locationId", agenda.otherRoom);

            List<MvcTestResult> results = atOnce(() -> agenda.book(marked), () -> agenda.book(ordinary));

            assertThat(status(results.get(0))).as(text(results.get(0))).isEqualTo(201);
            if (status(results.get(1)) == 409) {
                refused++;
                assertThat(text(results.get(1))).contains("appointment-practitioner-busy");
            } else {
                assertThat(status(results.get(1))).as(text(results.get(1))).isEqualTo(201);
                assertThat(createdAt(results.get(1))).isLessThan(createdAt(results.get(0)));
            }
        }
        assertThat(refused).as("rounds in which the marked one was first").isBetween(0, ROUNDS);
    }

    @Test
    void ofTwoOrdinaryAppointmentsAtOnceOneIsRefused() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Instant start = TEN.plus(Duration.ofDays(round));
            Map<String, Object> one = agenda.booking(start);
            Map<String, Object> other =
                    with(agenda.booking(start.plus(Duration.ofMinutes(10))), "locationId", agenda.otherRoom);

            List<MvcTestResult> results = atOnce(() -> agenda.book(one), () -> agenda.book(other));

            assertThat(results).extracting(AppointmentConcurrencyTests::status).containsExactlyInAnyOrder(201, 409);
        }
    }

    /**
     * Two appointments swap practitioner and room at once: each change takes the four locks, in the same order. Taken
     * in the order of each request, PostgreSQL would abort one of the two for a deadlock, which would be a 500.
     */
    @Test
    void crossedMovesNeverWaitForEachOther() throws Exception {
        String one = agenda.booked(agenda.booking(TEN));
        Map<String, Object> second = agenda.booking(TEN.plus(Duration.ofHours(1)));
        second.put("practitionerRoleId", agenda.otherPractitioner);
        second.put("locationId", agenda.otherRoom);
        String other = agenda.booked(second);

        for (int round = 0; round < ROUNDS; round++) {
            int version = round;
            boolean crossed = round % 2 == 0;
            List<MvcTestResult> results = atOnce(
                    () -> agenda.move(one, version, place(TEN, crossed)),
                    () -> agenda.move(other, version, place(TEN.plus(Duration.ofHours(1)), !crossed)));

            assertThat(results).extracting(AppointmentConcurrencyTests::status).containsExactly(200, 200);
        }
    }

    private Map<String, Object> place(Instant start, boolean second) {
        Map<String, Object> slot = agenda.slot(start);
        if (second) {
            slot.put("practitionerRoleId", agenda.otherPractitioner);
            slot.put("locationId", agenda.otherRoom);
        }
        return slot;
    }

    /** UUID v7: the first 48 bits are the time it was created, and the next ones keep the order within it. */
    private static long createdAt(MvcTestResult created) {
        return java.util.UUID.fromString(AgendaFixture.read(created, "$.id")).getMostSignificantBits();
    }

    private static int status(MvcTestResult result) {
        return result.getResponse().getStatus();
    }

    private static List<MvcTestResult> atOnce(Supplier<MvcTestResult> one, Supplier<MvcTestResult> other)
            throws Exception {
        CyclicBarrier together = new CyclicBarrier(2);
        CompletableFuture<MvcTestResult> first = CompletableFuture.supplyAsync(() -> after(together, one));
        CompletableFuture<MvcTestResult> second = CompletableFuture.supplyAsync(() -> after(together, other));
        return List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
    }

    private static MvcTestResult after(CyclicBarrier together, Supplier<MvcTestResult> request) {
        try {
            together.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return request.get();
    }
}
