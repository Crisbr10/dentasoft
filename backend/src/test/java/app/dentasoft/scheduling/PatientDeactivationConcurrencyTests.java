package app.dentasoft.scheduling;

import static app.dentasoft.scheduling.AgendaFixture.ADMIN;
import static app.dentasoft.scheduling.AgendaFixture.CLINIC_A;
import static app.dentasoft.scheduling.AgendaFixture.TEN;
import static app.dentasoft.scheduling.AgendaFixture.assertConflict;
import static app.dentasoft.scheduling.AgendaFixture.text;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestPostgresConfiguration;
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
 * A patient's deactivation at the same time as something else in the agenda (M04-T10, ADR 0043): no appointment slips
 * in, nobody deadlocks, and editing a record holds nobody's agenda.
 */
@IntegrationTest
@AutoConfigureMockMvc
class PatientDeactivationConcurrencyTests {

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

    /** The deactivation has locked the patient and is about to commit: the appointment waits, and then is refused. */
    @Test
    void anAppointmentGivenDuringTheDeactivationIsRefused() throws Exception {
        MvcTestResult answer = duringTheDeactivation(() -> agenda.book(agenda.booking(TEN)));

        assertThat(status(answer)).as(text(answer)).isEqualTo(404);
        assertThat(activeAppointments()).isZero();
    }

    /** A past one that nobody closed, which the deactivation leaves alone, does not come back to the future. */
    @Test
    void anAppointmentMovedDuringTheDeactivationIsRefused() throws Exception {
        String unclosed = agenda.booked(agenda.booking(TEN));
        AgendaFixture.startAt(unclosed, Instant.now().minus(Duration.ofDays(1)));

        MvcTestResult answer = duringTheDeactivation(() -> agenda.move(unclosed, 0, agenda.slot(TEN)));

        assertConflict(answer, "appointment-patient-deactivated");
    }

    @Test
    void aMissedAppointmentIsNotRecoveredDuringTheDeactivation() throws Exception {
        String missed = agenda.booked(agenda.booking(TEN));
        AgendaFixture.startAt(missed, Instant.now());
        assertThat(agenda.changeStatus(missed, 0, "NO_SHOW")).hasStatusOk();

        MvcTestResult answer = duringTheDeactivation(() -> agenda.changeStatus(missed, 1, "ARRIVED"));

        assertConflict(answer, "appointment-patient-deactivated");
        assertThat(activeAppointments()).isZero();
    }

    /** The other order: the appointment is being written, so the deactivation waits, sees it and warns again. */
    @Test
    void aDeactivationWaitsForTheAppointmentBeingWritten() throws Exception {
        CompletableFuture<MvcTestResult> booking;
        CompletableFuture<MvcTestResult> deactivation;
        try (Connection holder = holding("appointment")) {
            booking = CompletableFuture.supplyAsync(() -> agenda.book(agenda.booking(TEN)));
            awaitWaiting(1);
            deactivation = CompletableFuture.supplyAsync(() -> agenda.deactivate(agenda.patient, List.of()));
            awaitWaiting(2);
            holder.rollback();
        }

        assertThat(status(result(booking))).isEqualTo(201);
        assertConflict(result(deactivation), "patient-appointments-changed");
    }

    /** The patient arrives when the first appointment is already cancelled: that one comes back too. */
    @Test
    void aStatusChangedInTheMiddleRollsEverythingBack() throws Exception {
        String first = agenda.booked(agenda.booking(TEN));
        String second = agenda.booked(agenda.booking(TEN.plus(Duration.ofDays(1))));
        List<Map<String, Object>> seen = agenda.upcoming(agenda.patient);
        CompletableFuture<MvcTestResult> deactivation;
        try (Connection holder = AgendaFixture.asOwnerInClinicA()) {
            holder.setAutoCommit(false);
            try (PreparedStatement arrival = holder.prepareStatement(
                    "UPDATE appointment SET status = 'ARRIVED', version = version + 1 WHERE id = ?")) {
                arrival.setObject(1, UUID.fromString(second));
                arrival.executeUpdate();
            }
            deactivation = CompletableFuture.supplyAsync(() -> agenda.deactivate(agenda.patient, seen));
            awaitWaiting(1);
            holder.commit();
        }

        assertConflict(result(deactivation), "patient-appointments-changed");
        assertThat(activeAppointments()).isEqualTo(2);
        // As it was, version included.
        assertThat(agenda.upcoming(agenda.patient)).extracting("id", "version").containsExactly(tuple(first, 0));
    }

    /**
     * Two patients with the same practitioners and rooms in opposite orders: each deactivation takes every lock in one
     * call, sorted. One call for each appointment would deadlock, which would be a 500.
     */
    @Test
    void deactivationsThatShareTheAgendaNeverDeadlock() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Instant start = TEN.plus(Duration.ofDays(round));
            UUID one = agenda.addPatient(100 + 2 * round);
            UUID other = agenda.addPatient(101 + 2 * round);
            agenda.booked(place(one, start, false));
            agenda.booked(place(one, start.plus(Duration.ofHours(1)), true));
            agenda.booked(place(other, start, true));
            agenda.booked(place(other, start.plus(Duration.ofHours(1)), false));
            List<Map<String, Object>> ofOne = agenda.upcoming(one);
            List<Map<String, Object>> ofOther = agenda.upcoming(other);

            List<MvcTestResult> results =
                    atOnce(() -> agenda.deactivate(one, ofOne), () -> agenda.deactivate(other, ofOther));

            assertThat(results)
                    .extracting(PatientDeactivationConcurrencyTests::status)
                    .containsExactly(204, 204);
        }
        assertThat(activeAppointments()).isZero();
    }

    /** The locks of a deactivation and those of a move of the same patient's appointment, in the same order. */
    @Test
    void aDeactivationAndAMoveNeverDeadlock() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Instant start = TEN.plus(Duration.ofDays(round));
            UUID patient = agenda.addPatient(100 + round);
            String appointment = agenda.booked(place(patient, start, false));
            agenda.booked(place(patient, start.plus(Duration.ofHours(1)), true));
            List<Map<String, Object>> seen = agenda.upcoming(patient);
            Map<String, Object> target = place(patient, start.plus(Duration.ofHours(3)), true);
            target.keySet().removeAll(List.of("patientId", "visitType"));

            List<MvcTestResult> results =
                    atOnce(() -> agenda.deactivate(patient, seen), () -> agenda.move(appointment, 0, target));

            // Whoever is first wins, and the other one is told.
            assertThat(results)
                    .extracting(PatientDeactivationConcurrencyTests::status)
                    .satisfiesAnyOf(
                            both -> assertThat(both).isEqualTo(List.of(204, 409)),
                            both -> assertThat(both).isEqualTo(List.of(409, 200)));
        }
    }

    /**
     * Someone is saving the record of a patient: neither the agenda of their practitioner nor their own appointments
     * wait for it.
     */
    @Test
    void editingARecordHoldsNoAppointment() throws Exception {
        UUID other = agenda.addPatient(2);
        String appointment = agenda.booked(agenda.booking(TEN));
        try (Connection holder = AgendaFixture.asOwnerInClinicA()) {
            holder.setAutoCommit(false);
            // As saving the record locks it, and as every change of their clinical data does.
            try (PreparedStatement statement =
                    holder.prepareStatement("SELECT 1 FROM patient WHERE id = ? FOR NO KEY UPDATE")) {
                statement.setObject(1, agenda.patient);
                statement.execute();
            }
            CompletableFuture<List<MvcTestResult>> answers = CompletableFuture.supplyAsync(() -> List.of(
                    agenda.book(agenda.booking(TEN.plus(Duration.ofDays(1)))),
                    agenda.move(appointment, 0, agenda.slot(TEN.plus(Duration.ofDays(2)))),
                    agenda.book(place(other, TEN.plus(Duration.ofDays(3)), false))));

            assertThat(answers.get(20, TimeUnit.SECONDS))
                    .extracting(PatientDeactivationConcurrencyTests::status)
                    .containsExactly(201, 200, 201);
            holder.rollback();
        }
    }

    // The appointments left to a deactivated patient

    /** The cancellation has the patient: the reactivation waits, and finds the appointment cancelled. */
    @Test
    void aReactivationWaitsForTheCancellationOfWhatWasLeft() throws Exception {
        UUID patient = agenda.addPatient(2);
        List<Map<String, Object>> seen = leftTo(patient);
        CompletableFuture<MvcTestResult> cancellation;
        CompletableFuture<MvcTestResult> reactivation;
        try (Connection holder = holding("appointment_status_history")) {
            cancellation = CompletableFuture.supplyAsync(() -> agenda.cancelLeft(patient, ADMIN, CLINIC_A, seen));
            awaitWaiting(1);
            reactivation = CompletableFuture.supplyAsync(() -> agenda.reactivate(patient));
            awaitWaiting(2);
            holder.rollback();
        }

        assertThat(status(result(cancellation))).isEqualTo(204);
        assertThat(status(result(reactivation))).isEqualTo(200);
        assertThat(activeAppointments()).isZero();
    }

    /** The other order: the patient is in use again when the cancellation gets them, so it cancels nothing. */
    @Test
    void aCancellationDuringAReactivationIsRefused() throws Exception {
        UUID patient = agenda.addPatient(2);
        List<Map<String, Object>> seen = leftTo(patient);
        CompletableFuture<MvcTestResult> reactivation;
        CompletableFuture<MvcTestResult> cancellation;
        try (Connection holder = holding("patient_status_change")) {
            reactivation = CompletableFuture.supplyAsync(() -> agenda.reactivate(patient));
            awaitWaiting(1);
            cancellation = CompletableFuture.supplyAsync(() -> agenda.cancelLeft(patient, ADMIN, CLINIC_A, seen));
            awaitWaiting(2);
            holder.rollback();
        }

        assertThat(status(result(reactivation))).isEqualTo(200);
        assertConflict(result(cancellation), "patient-status-conflict");
        assertThat(activeAppointments()).isEqualTo(1);
    }

    /** As in the deactivation: if one of what was left cannot be cancelled, none is. */
    @Test
    void whatWasLeftIsCancelledWholeOrNotAtAll() throws Exception {
        UUID patient = agenda.addPatient(2);
        String first = agenda.booked(agenda.booking(TEN));
        String second = agenda.booked(agenda.booking(TEN.plus(Duration.ofDays(1))));
        agenda.deactivatePatient(patient);
        AgendaFixture.giveTo(first, patient);
        AgendaFixture.giveTo(second, patient);
        List<Map<String, Object>> seen = List.of(Map.of("id", first, "version", 0), Map.of("id", second, "version", 0));
        CompletableFuture<MvcTestResult> cancellation;
        try (Connection holder = AgendaFixture.asOwnerInClinicA()) {
            holder.setAutoCommit(false);
            try (PreparedStatement arrival = holder.prepareStatement(
                    "UPDATE appointment SET status = 'ARRIVED', version = version + 1 WHERE id = ?")) {
                arrival.setObject(1, UUID.fromString(second));
                arrival.executeUpdate();
            }
            cancellation = CompletableFuture.supplyAsync(() -> agenda.cancelLeft(patient, ADMIN, CLINIC_A, seen));
            awaitWaiting(1);
            holder.commit();
        }

        assertConflict(result(cancellation), "patient-appointments-changed");
        assertThat(activeAppointments()).isEqualTo(2);
    }

    // The block of a patient whose retention period has expired (M04-T08)

    /** The block has the patient and is about to commit: the appointment waits, and then is refused. */
    @Test
    void anAppointmentGivenDuringTheBlockIsRefused() throws Exception {
        AgendaFixture.admittedLongAgo(agenda.patient);
        CompletableFuture<MvcTestResult> block;
        CompletableFuture<MvcTestResult> booking;
        try (Connection holder = holding("patient_erasure")) {
            block = CompletableFuture.supplyAsync(() -> agenda.block(agenda.patient));
            awaitWaiting(1);
            booking = CompletableFuture.supplyAsync(() -> agenda.book(agenda.booking(TEN)));
            awaitWaiting(2);
            holder.rollback();
        }

        assertThat(status(result(block))).isEqualTo(200);
        assertThat(status(result(booking))).isEqualTo(404);
        assertThat(activeAppointments()).isZero();
    }

    /** The other order: the block waits for the appointment, sees it and is refused. */
    @Test
    void aBlockWaitsForTheAppointmentBeingWritten() throws Exception {
        AgendaFixture.admittedLongAgo(agenda.patient);
        CompletableFuture<MvcTestResult> booking;
        CompletableFuture<MvcTestResult> block;
        try (Connection holder = holding("appointment")) {
            booking = CompletableFuture.supplyAsync(() -> agenda.book(agenda.booking(TEN)));
            awaitWaiting(1);
            block = CompletableFuture.supplyAsync(() -> agenda.block(agenda.patient));
            awaitWaiting(2);
            holder.rollback();
        }

        assertThat(status(result(booking))).isEqualTo(201);
        assertThat(status(result(block))).isEqualTo(409);
        assertThat(activeAppointments()).isEqualTo(1);
    }

    /** Deactivates the patient, leaves them an appointment and says what an administrator is shown of it. */
    private List<Map<String, Object>> leftTo(UUID patient) throws SQLException {
        agenda.deactivatePatient(patient);
        String appointment = agenda.booked(agenda.booking(TEN));
        AgendaFixture.giveTo(appointment, patient);
        return List.of(Map.of("id", appointment, "version", 0));
    }

    /** What {@code request} answers if it comes when the deactivation has done everything but commit. */
    private MvcTestResult duringTheDeactivation(Supplier<MvcTestResult> request) throws Exception {
        CompletableFuture<MvcTestResult> deactivation;
        CompletableFuture<MvcTestResult> answer;
        try (Connection holder = holding("patient_status_change")) {
            deactivation = CompletableFuture.supplyAsync(() -> agenda.deactivate(agenda.patient, List.of()));
            awaitWaiting(1);
            answer = CompletableFuture.supplyAsync(request);
            awaitWaiting(2);
            holder.rollback();
        }
        assertThat(status(result(deactivation))).isEqualTo(204);
        return result(answer);
    }

    /** Holds the table until its connection ends: reads go on, writes wait. */
    private static Connection holding(String table) throws SQLException {
        Connection holder = TestPostgresConfiguration.connectAsOwner();
        holder.setAutoCommit(false);
        try (Statement statement = holder.createStatement()) {
            statement.execute("LOCK TABLE " + table + " IN SHARE ROW EXCLUSIVE MODE");
        }
        return holder;
    }

    /** Waits, polling {@code pg_locks}, until {@code count} transactions wait for a lock of any kind. */
    private static void awaitWaiting(int count) throws Exception {
        Instant limit = Instant.now().plusSeconds(20);
        try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                PreparedStatement waiting =
                        connection.prepareStatement("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted")) {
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

    private static int activeAppointments() throws SQLException {
        try (Connection connection = AgendaFixture.asOwnerInClinicA();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT count(*) FROM appointment WHERE status NOT IN ('CANCELLED', 'NO_SHOW', 'FULFILLED')");
                ResultSet count = statement.executeQuery()) {
            count.next();
            return count.getInt(1);
        }
    }

    private Map<String, Object> place(UUID patient, Instant start, boolean second) {
        Map<String, Object> body = with(agenda.booking(start), "patientId", patient);
        if (second) {
            body.put("practitionerRoleId", agenda.otherPractitioner);
            body.put("locationId", agenda.otherRoom);
        }
        return body;
    }

    private static MvcTestResult result(CompletableFuture<MvcTestResult> request) throws Exception {
        return request.get(30, TimeUnit.SECONDS);
    }

    private static int status(MvcTestResult result) {
        return result.getResponse().getStatus();
    }

    private static List<MvcTestResult> atOnce(Supplier<MvcTestResult> one, Supplier<MvcTestResult> other)
            throws Exception {
        CyclicBarrier together = new CyclicBarrier(2);
        CompletableFuture<MvcTestResult> first = CompletableFuture.supplyAsync(() -> after(together, one));
        CompletableFuture<MvcTestResult> second = CompletableFuture.supplyAsync(() -> after(together, other));
        return List.of(result(first), result(second));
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
