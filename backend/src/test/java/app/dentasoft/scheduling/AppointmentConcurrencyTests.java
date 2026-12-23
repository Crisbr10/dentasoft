package app.dentasoft.scheduling;

import static app.dentasoft.scheduling.AgendaFixture.TEN;
import static app.dentasoft.scheduling.AgendaFixture.assertConflict;
import static app.dentasoft.scheduling.AgendaFixture.special;
import static app.dentasoft.scheduling.AgendaFixture.text;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestPostgresConfiguration;
import app.dentasoft.shared.ApiSecurity;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
        for (int round = 0; round < ROUNDS; round++) {
            Instant start = TEN.plus(Duration.ofDays(round));
            Map<String, Object> marked = special(agenda.booking(start));
            Map<String, Object> ordinary = with(agenda.booking(start), "locationId", agenda.otherRoom);

            List<MvcTestResult> results = atOnce(() -> agenda.book(marked), () -> agenda.book(ordinary));

            assertThat(status(results.get(0))).as(text(results.get(0))).isEqualTo(201);
            if (status(results.get(1)) == 409) {
                assertThat(text(results.get(1))).contains("appointment-practitioner-busy");
            } else {
                assertThat(status(results.get(1))).as(text(results.get(1))).isEqualTo(201);
                assertThat(createdAt(results.get(1))).isLessThan(createdAt(results.get(0)));
            }
        }
    }

    /**
     * The same two, always in the order that matters: the marked one has checked the agenda and waits to write its row
     * (the test holds the table), so the other cannot see it yet. Only the advisory lock makes it wait and see it.
     */
    @Test
    void anOrdinaryAppointmentWaitsForTheSpecialCaseBeingWritten() throws Exception {
        Map<String, Object> ordinary = with(agenda.booking(TEN), "locationId", agenda.otherRoom);
        CompletableFuture<MvcTestResult> marked;
        CompletableFuture<MvcTestResult> second;
        try (Connection holder = TestPostgresConfiguration.connectAsOwner()) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                // Reads go on, writes wait.
                statement.execute("LOCK TABLE appointment IN SHARE ROW EXCLUSIVE MODE");
            }
            marked = CompletableFuture.supplyAsync(() -> agenda.book(special(agenda.booking(TEN))));
            awaitWaiting(1);
            second = CompletableFuture.supplyAsync(() -> agenda.book(ordinary));
            awaitWaiting(2);
            holder.rollback();
        }

        assertThat(status(marked.get(30, TimeUnit.SECONDS))).isEqualTo(201);
        assertConflict(second.get(30, TimeUnit.SECONDS), "appointment-practitioner-busy");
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

    /** A special case without a room: nothing but the key stops the second one. */
    @Test
    void ofTheSameRequestTwiceAtOnceOnlyOneGivesTheAppointment() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            UUID key = UUID.randomUUID();
            Map<String, Object> body =
                    special(with(agenda.booking(TEN.plus(Duration.ofDays(round))), "locationId", null));

            List<MvcTestResult> results =
                    atOnce(() -> agenda.bookWithKey(key, body), () -> agenda.bookWithKey(key, body));

            assertThat(results).extracting(AppointmentConcurrencyTests::status).containsExactly(201, 201);
            assertThat(results).extracting(AppointmentConcurrencyTests::id).containsOnly(id(results.get(0)));
            assertThat(results)
                    .extracting(AppointmentConcurrencyTests::replayed)
                    .containsExactlyInAnyOrder(false, true);
        }
        assertThat(AgendaFixture.<Integer>read(agenda.get(""), "$.page.totalElements"))
                .isEqualTo(ROUNDS);
    }

    /** The same, always in the order that matters: the first one is still writing its row when the second arrives. */
    @Test
    void aRepetitionWaitsForTheRequestBeingWritten() throws Exception {
        UUID key = UUID.randomUUID();
        CompletableFuture<MvcTestResult> first;
        CompletableFuture<MvcTestResult> repeated;
        try (Connection holder = TestPostgresConfiguration.connectAsOwner()) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("LOCK TABLE appointment IN SHARE ROW EXCLUSIVE MODE");
            }
            first = CompletableFuture.supplyAsync(() -> agenda.bookWithKey(key, agenda.booking(TEN)));
            awaitWaiting(1);
            repeated = CompletableFuture.supplyAsync(() -> agenda.bookWithKey(key, agenda.booking(TEN)));
            awaitWaiting(2);
            holder.rollback();
        }

        MvcTestResult given = first.get(30, TimeUnit.SECONDS);
        MvcTestResult answer = repeated.get(30, TimeUnit.SECONDS);
        assertThat(List.of(status(given), status(answer))).containsExactly(201, 201);
        assertThat(id(answer)).isEqualTo(id(given));
        assertThat(replayed(given)).isFalse();
        assertThat(replayed(answer)).isTrue();
    }

    /**
     * The same key at once for the same practitioner and room, with other content: both take the same three locks. If
     * their order were not fixed, PostgreSQL would abort one for a deadlock, which would be a 500. That the key is
     * sorted among the others, and not locked in a turn of its own, is {@code AppointmentTransitionsTests}'. Only two
     * at once: the tests' pool has two connections.
     */
    @Test
    void requestsWithTheSameKeyAndPlaceNeverDeadlock() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Instant start = TEN.plus(Duration.ofDays(round));
            UUID key = UUID.randomUUID();

            List<MvcTestResult> results = atOnce(
                    () -> agenda.bookWithKey(key, agenda.booking(start)),
                    () -> agenda.bookWithKey(key, with(agenda.booking(start), "notes", "Notas inventadas")));

            assertThat(results).extracting(AppointmentConcurrencyTests::status).containsExactlyInAnyOrder(201, 422);
        }
    }

    /** Waits, polling {@code pg_locks}, until {@code count} transactions wait for the table or an advisory lock. */
    private static void awaitWaiting(int count) throws Exception {
        Instant limit = Instant.now().plusSeconds(20);
        try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                PreparedStatement waiting = connection.prepareStatement("SELECT count(DISTINCT pid) FROM pg_locks"
                        + " WHERE NOT granted AND locktype IN ('relation', 'advisory')")) {
            while (Instant.now().isBefore(limit)) {
                try (ResultSet rows = waiting.executeQuery()) {
                    rows.next();
                    if (rows.getInt(1) >= count) {
                        return;
                    }
                }
                Thread.sleep(20);
            }
        }
        throw new AssertionError("fewer than " + count + " transactions waited");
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
        return UUID.fromString(AgendaFixture.read(created, "$.id")).getMostSignificantBits();
    }

    private static String id(MvcTestResult result) {
        return AgendaFixture.read(result, "$.id");
    }

    private static boolean replayed(MvcTestResult result) {
        return "true".equals(result.getResponse().getHeader(ApiSecurity.IDEMPOTENT_REPLAYED_HEADER));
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
