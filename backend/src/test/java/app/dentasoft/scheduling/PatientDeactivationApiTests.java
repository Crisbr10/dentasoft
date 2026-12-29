package app.dentasoft.scheduling;

import static app.dentasoft.SecurityResponses.assertForbidden;
import static app.dentasoft.scheduling.AgendaFixture.ADMIN;
import static app.dentasoft.scheduling.AgendaFixture.BILLING;
import static app.dentasoft.scheduling.AgendaFixture.CLINIC_A;
import static app.dentasoft.scheduling.AgendaFixture.CLINIC_B;
import static app.dentasoft.scheduling.AgendaFixture.DENTIST;
import static app.dentasoft.scheduling.AgendaFixture.HYGIENIST;
import static app.dentasoft.scheduling.AgendaFixture.RECEPTIONIST;
import static app.dentasoft.scheduling.AgendaFixture.RECEPTIONIST_B;
import static app.dentasoft.scheduling.AgendaFixture.TEN;
import static app.dentasoft.scheduling.AgendaFixture.assertConflict;
import static app.dentasoft.scheduling.AgendaFixture.read;
import static app.dentasoft.scheduling.AgendaFixture.text;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import app.dentasoft.IntegrationTest;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * What the deactivation of a patient does with their appointments (M04-T10, ADR 0043): it warns of them, cancels the
 * ones to come that the user saw, all or none, and is refused while one is under way.
 */
@IntegrationTest
@AutoConfigureMockMvc
class PatientDeactivationApiTests {

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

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

    // The warning

    @Test
    void theWarningSaysWhatIsToComeWhatIsUnderWayAndWhatNobodyClosed() throws SQLException {
        String later = booked(5);
        String sooner = booked(1);
        agenda.through(sooner, "CONFIRMED");
        // It began, and has not ended yet: it still counts as one to come.
        String begun = booked(2);
        AgendaFixture.startAt(begun, NOW.minus(Duration.ofMinutes(10)));
        String unclosed = booked(3);
        AgendaFixture.startAt(unclosed, NOW.minus(Duration.ofDays(400)));
        String arrived = booked(4);
        agenda.through(arrived, "ARRIVED");
        AgendaFixture.startAt(arrived, NOW.minus(Duration.ofDays(2)));
        // These ask for nothing.
        agenda.through(booked(6), "CANCELLED");
        agenda.through(booked(7), "ARRIVED", "IN_PROGRESS", "FULFILLED");
        agenda.booked(with(agenda.booking(TEN), "patientId", agenda.addPatient(2)));

        MvcTestResult pending = agenda.pending(agenda.patient, RECEPTIONIST, CLINIC_A);

        assertThat(pending).hasStatus(HttpStatus.OK);
        assertThat(AgendaFixture.<List<String>>read(pending, "$.upcoming[*].id"))
                .containsExactly(begun, sooner, later);
        assertThat(AgendaFixture.<List<String>>read(pending, "$.underWay[*].id"))
                .containsExactly(arrived);
        assertThat(AgendaFixture.<List<String>>read(pending, "$.unclosed[*].id"))
                .containsExactly(unclosed);
        assertThat(AgendaFixture.<String>read(pending, "$.timeZone")).isEqualTo("Europe/Madrid");
        // Times and identifiers, nothing else of the appointment.
        assertThat(AgendaFixture.<Map<String, Object>>read(pending, "$.upcoming[0]"))
                .containsOnlyKeys("id", "version", "startsAt", "endsAt");
    }

    @Test
    void whoDeactivatesIsWarnedAndTheReadIsAudited() throws SQLException {
        for (UUID user : List.of(ADMIN, RECEPTIONIST)) {
            List<String> before = listReads(user);
            assertThat(agenda.pending(agenda.patient, user, CLINIC_A)).hasStatus(HttpStatus.OK);
            assertThat(newReads(user, before)).containsExactly("SUCCESS");
        }
        for (UUID user : List.of(DENTIST, HYGIENIST, BILLING)) {
            List<String> before = listReads(user);
            assertForbidden(agenda.pending(agenda.patient, user, CLINIC_A));
            assertThat(newReads(user, before)).containsExactly("DENIED");
        }
    }

    @Test
    void anotherClinicsPatientHasNoWarningNorDeactivation() throws SQLException {
        String appointment = booked(1);

        assertThat(agenda.pending(agenda.patient, RECEPTIONIST_B, CLINIC_B)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(agenda.sendTo(
                        HttpMethod.POST,
                        "/api/v1/clinic/patients/" + agenda.patient + "/deactivation",
                        RECEPTIONIST_B,
                        CLINIC_B,
                        Map.of("reason", "DECEASED", "appointments", agenda.upcoming(agenda.patient))))
                .hasStatus(HttpStatus.NOT_FOUND);

        assertThat(status(appointment)).isEqualTo("SCHEDULED");
    }

    /** For reception a deactivated patient does not exist (ADR 0029); the administrator sees what is left. */
    @Test
    void onlyTheAdministratorIsToldOfADeactivatedPatient() {
        agenda.deactivatePatient(agenda.patient);

        assertThat(agenda.pending(agenda.patient, RECEPTIONIST, CLINIC_A)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(agenda.pending(agenda.patient, ADMIN, CLINIC_A)).hasStatus(HttpStatus.OK);
    }

    // The confirmation

    @Test
    void theDeactivationCancelsWhatIsToComeAndNothingElse() throws SQLException {
        String scheduled = booked(1);
        String confirmed = booked(2);
        agenda.through(confirmed, "CONFIRMED");
        String unclosed = booked(3);
        AgendaFixture.startAt(unclosed, NOW.minus(Duration.ofDays(1)));
        String cancelled = booked(4);
        agenda.through(cancelled, "CANCELLED");
        String missed = booked(5);
        AgendaFixture.startAt(missed, NOW.minus(Duration.ofDays(3)));
        agenda.through(missed, "NO_SHOW");
        String attended = booked(6);
        agenda.through(attended, "ARRIVED", "IN_PROGRESS", "FULFILLED");
        String ofAnother = agenda.booked(with(agenda.booking(TEN), "patientId", agenda.addPatient(2)));

        assertThat(agenda.deactivate(agenda.patient, agenda.upcoming(agenda.patient)))
                .hasStatus(HttpStatus.NO_CONTENT);

        assertThat(status(scheduled)).isEqualTo("CANCELLED");
        assertThat(status(confirmed)).isEqualTo("CANCELLED");
        assertThat(history(scheduled))
                .containsExactly(tuple(null, "SCHEDULED", RECEPTIONIST), tuple("SCHEDULED", "CANCELLED", RECEPTIONIST));
        assertThat(history(confirmed)).last().isEqualTo(tuple("CONFIRMED", "CANCELLED", RECEPTIONIST));
        assertThat(status(unclosed)).isEqualTo("SCHEDULED");
        assertThat(status(missed)).isEqualTo("NO_SHOW");
        assertThat(status(attended)).isEqualTo("FULFILLED");
        assertThat(history(cancelled)).hasSize(2);
        assertThat(status(ofAnother)).isEqualTo("SCHEDULED");
        // Their slots are free again.
        agenda.booked(with(agenda.booking(day(1)), "patientId", agenda.addPatient(3)));
        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(scheduled)))
                .extracting(StoredEntry::action, StoredEntry::actorId)
                .contains(tuple("UPDATE", RECEPTIONIST));
    }

    /** What was not seen is never cancelled: the client warns again (S3). */
    @Test
    void ifTheAppointmentsChangedSinceTheWarningNothingIsCancelled() {
        String first = booked(1);
        List<Map<String, Object>> seen = agenda.upcoming(agenda.patient);

        String another = booked(2);
        assertRefused(agenda.deactivate(agenda.patient, seen), "patient-appointments-changed");
        assertThat(status(another)).isEqualTo("SCHEDULED");

        seen = agenda.upcoming(agenda.patient);
        assertThat(agenda.move(first, 0, agenda.slot(day(9)))).hasStatusOk();
        assertRefused(agenda.deactivate(agenda.patient, seen), "patient-appointments-changed");

        seen = agenda.upcoming(agenda.patient);
        agenda.assignRoom(first, 1, agenda.otherRoom);
        assertRefused(agenda.deactivate(agenda.patient, seen), "patient-appointments-changed");

        seen = agenda.upcoming(agenda.patient);
        agenda.through(another, "CANCELLED");
        assertRefused(agenda.deactivate(agenda.patient, seen), "patient-appointments-changed");
        assertThat(status(first)).isEqualTo("SCHEDULED");

        assertThat(agenda.deactivate(agenda.patient, agenda.upcoming(agenda.patient)))
                .hasStatus(HttpStatus.NO_CONTENT);
        assertThat(status(first)).isEqualTo("CANCELLED");
    }

    /** A client that does not say what it saw saw nothing. */
    @Test
    void aConfirmationWithoutTheAppointmentsSawNone() {
        String appointment = booked(1);
        String path = "/api/v1/clinic/patients/" + agenda.patient + "/deactivation";
        Map<String, Object> body = Map.of("reason", "DECEASED");

        assertRefused(
                agenda.sendTo(HttpMethod.POST, path, RECEPTIONIST, CLINIC_A, body), "patient-appointments-changed");

        agenda.through(appointment, "CANCELLED");
        assertThat(agenda.sendTo(HttpMethod.POST, path, RECEPTIONIST, CLINIC_A, body))
                .hasStatus(HttpStatus.NO_CONTENT);
    }

    /** Another patient's appointment in the list is never cancelled. */
    @Test
    void anotherPatientsAppointmentIsNotCancelled() {
        booked(1);
        UUID other = agenda.addPatient(2);
        String ofAnother = agenda.booked(with(agenda.booking(TEN), "patientId", other));
        List<Map<String, Object>> seen = new ArrayList<>(agenda.upcoming(agenda.patient));
        seen.addAll(agenda.upcoming(other));

        assertRefused(agenda.deactivate(agenda.patient, seen), "patient-appointments-changed");

        assertThat(status(ofAnother)).isEqualTo("SCHEDULED");
    }

    @Test
    void theAppointmentsOfTheConfirmationAreValidated() {
        for (Map<String, Object> appointment :
                List.<Map<String, Object>>of(Map.of("version", 0), Map.of("id", UUID.randomUUID()))) {
            assertThat(agenda.deactivate(agenda.patient, List.of(appointment))).hasStatus(HttpStatus.BAD_REQUEST);
        }
    }

    /** Whatever its day: one that was forgotten has to be closed too. */
    @ParameterizedTest
    @ValueSource(strings = {"ARRIVED", "IN_PROGRESS"})
    void anAppointmentUnderWayRefusesTheDeactivation(String status) throws SQLException {
        String upcoming = booked(1);
        String underWay = booked(2);
        agenda.through(underWay, "ARRIVED");
        AgendaFixture.forceStatus(underWay, status);
        AgendaFixture.startAt(underWay, NOW.minus(Duration.ofDays(30)));

        assertRefused(
                agenda.deactivate(agenda.patient, agenda.upcoming(agenda.patient)), "patient-appointment-under-way");

        assertThat(status(upcoming)).isEqualTo("SCHEDULED");
    }

    /** All or nothing: the second appointment cannot be written, so neither the first one nor the patient changes. */
    @Test
    void ifOneCancellationFailsNothingChanges() throws SQLException {
        String one = booked(1);
        String other = booked(2);
        agenda.through(other, "CONFIRMED");
        // The owner makes the database refuse the history of the second one, the only confirmed one.
        try (Connection connection = AgendaFixture.asOwnerInClinicA();
                Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE appointment_status_history ADD CONSTRAINT test_refuses_one"
                    + " CHECK (to_status <> 'CANCELLED' OR from_status <> 'CONFIRMED') NOT VALID");
        }
        try {
            assertThat(agenda.deactivate(agenda.patient, agenda.upcoming(agenda.patient)))
                    .hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        } finally {
            try (Connection connection = AgendaFixture.asOwnerInClinicA();
                    Statement statement = connection.createStatement()) {
                statement.execute("ALTER TABLE appointment_status_history DROP CONSTRAINT test_refuses_one");
            }
        }

        assertThat(status(one)).isEqualTo("SCHEDULED");
        assertThat(status(other)).isEqualTo("CONFIRMED");
        assertThat(history(one)).hasSize(1);
        assertThat(patientInUse()).isTrue();
    }

    // Where a cancellation came from (V034)

    /** From where it was cancelled, whoever the patient is: the agenda is the agenda also once they are deactivated. */
    @Test
    void theHistorySaysWhereEachCancellationCameFrom() throws SQLException {
        String inTheAgenda = booked(1);
        agenda.through(inTheAgenda, "CANCELLED");
        String byTheDeactivation = booked(2);
        agenda.deactivatePatient(agenda.patient);
        String afterwards = agenda.booked(with(agenda.booking(day(3)), "patientId", agenda.addPatient(2)));
        AgendaFixture.giveTo(afterwards, agenda.patient);
        assertThat(agenda.changeStatus(afterwards, 0, "CANCELLED")).hasStatusOk();

        assertThat(origins(inTheAgenda)).containsExactly(null, "AGENDA");
        assertThat(origins(byTheDeactivation)).containsExactly(null, "PATIENT_DEACTIVATION");
        assertThat(origins(afterwards)).containsExactly(null, "AGENDA");
    }

    @Test
    void anOldCancellationWithoutOriginIsStillRead() throws SQLException {
        String old = booked(1);
        OldCancellations.insert(CLINIC_A, UUID.fromString(old));

        assertThat(AgendaFixture.<List<String>>read(agenda.get("/" + old + "/status-history"), "$[*].toStatus"))
                .containsExactly("SCHEDULED", "CANCELLED");
        assertThat(origins(old)).containsExactly(null, null);
    }

    // Afterwards

    @Test
    void reactivatingDoesNotRecoverTheCancelledAppointments() {
        String appointment = booked(1);
        agenda.deactivatePatient(agenda.patient);

        assertThat(agenda.sendTo(
                        HttpMethod.POST,
                        "/api/v1/clinic/patients/" + agenda.patient + "/reactivation",
                        ADMIN,
                        CLINIC_A,
                        Map.of("reason", "PATIENT_RETURNED")))
                .hasStatusOk();

        assertThat(status(appointment)).isEqualTo("CANCELLED");
    }

    /** What nobody closed is still closed once the patient is deactivated: it is their last care (ADR 0029). */
    @Test
    void anAppointmentNobodyClosedIsClosedAfterTheDeactivation() throws SQLException {
        String attended = booked(1);
        AgendaFixture.startAt(attended, NOW.minus(Duration.ofDays(1)));
        String missed = booked(2);
        AgendaFixture.startAt(missed, NOW.minus(Duration.ofDays(2)));
        agenda.deactivatePatient(agenda.patient);

        assertThat(agenda.assignRoom(attended, 0, agenda.otherRoom)).hasStatusOk();
        assertThat(agenda.changeStatus(attended, 1, "ARRIVED")).hasStatusOk();
        assertThat(agenda.changeStatus(attended, 2, "IN_PROGRESS")).hasStatusOk();
        assertThat(agenda.changeStatus(attended, 3, "FULFILLED")).hasStatusOk();
        assertThat(agenda.changeStatus(missed, 0, "NO_SHOW")).hasStatusOk();
    }

    /** Neither moved nor recovered, only cancelled, until the patient is reactivated. */
    @Test
    void anAppointmentOfADeactivatedPatientOnlyGetsCancelled() throws SQLException {
        String appointment = booked(1);
        String missed = booked(2);
        agenda.deactivatePatient(agenda.patient);
        // As those that were already deactivated before M04-T10.
        AgendaFixture.forceStatus(appointment, "SCHEDULED");
        AgendaFixture.forceStatus(missed, "NO_SHOW");
        AgendaFixture.startAt(missed, NOW);

        assertConflict(agenda.move(appointment, 1, agenda.slot(day(9))), "appointment-patient-deactivated");
        assertConflict(agenda.changeStatus(missed, 1, "ARRIVED"), "appointment-patient-deactivated");
        assertThat(agenda.book(agenda.booking(day(8)))).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(agenda.changeStatus(appointment, 1, "CANCELLED")).hasStatusOk();
    }

    private void assertRefused(MvcTestResult result, String code) {
        assertConflict(result, code);
        assertThat(patientInUse()).as(text(result)).isTrue();
    }

    private boolean patientInUse() {
        return agenda.sendTo(HttpMethod.GET, "/api/v1/clinic/patients/" + agenda.patient, RECEPTIONIST, CLINIC_A, null)
                        .getResponse()
                        .getStatus()
                == 200;
    }

    /** An appointment of the patient, {@code days} days after the invented one. */
    private String booked(int days) {
        return agenda.booked(agenda.booking(day(days)));
    }

    private static Instant day(int days) {
        return TEN.plus(Duration.ofDays(days));
    }

    private String status(String appointment) {
        return read(agenda.get("/" + appointment), "$.status");
    }

    private List<String> origins(String appointment) {
        return read(agenda.get("/" + appointment + "/status-history"), "$[*].cancellationOrigin");
    }

    private static List<Tuple> history(String appointment) throws SQLException {
        try (Connection connection = AgendaFixture.asOwnerInClinicA();
                PreparedStatement statement =
                        connection.prepareStatement("SELECT from_status, to_status, created_by FROM"
                                + " appointment_status_history WHERE appointment_id = ? ORDER BY created_at, id")) {
            statement.setObject(1, UUID.fromString(appointment));
            try (ResultSet rows = statement.executeQuery()) {
                List<Tuple> found = new ArrayList<>();
                while (rows.next()) {
                    found.add(tuple(rows.getString(1), rows.getString(2), rows.getObject(3, UUID.class)));
                }
                return found;
            }
        }
    }

    /** The audit log is never emptied: the reads of other tests stay in it. */
    private static List<String> newReads(UUID user, List<String> before) throws SQLException {
        List<String> all = listReads(user);
        return all.subList(before.size(), all.size());
    }

    private static List<String> listReads(UUID user) throws SQLException {
        return AuditLogDatabase.entries(CLINIC_A, CLINIC_A).stream()
                .filter(entry -> entry.entityType().equals("APPOINTMENT") && user.equals(entry.actorId()))
                .map(StoredEntry::outcome)
                .toList();
    }
}
