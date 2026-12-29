package app.dentasoft.scheduling;

import static app.dentasoft.SecurityResponses.assertForbidden;
import static app.dentasoft.scheduling.AgendaFixture.ADMIN;
import static app.dentasoft.scheduling.AgendaFixture.ADMIN_B;
import static app.dentasoft.scheduling.AgendaFixture.BILLING;
import static app.dentasoft.scheduling.AgendaFixture.CLINIC_A;
import static app.dentasoft.scheduling.AgendaFixture.CLINIC_B;
import static app.dentasoft.scheduling.AgendaFixture.DENTIST;
import static app.dentasoft.scheduling.AgendaFixture.HYGIENIST;
import static app.dentasoft.scheduling.AgendaFixture.RECEPTIONIST;
import static app.dentasoft.scheduling.AgendaFixture.TEN;
import static app.dentasoft.scheduling.AgendaFixture.assertConflict;
import static app.dentasoft.scheduling.AgendaFixture.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import app.dentasoft.IntegrationTest;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * The patients who were already deactivated with appointments to come (M04-T10, ADR 0043): how many there are, which
 * ones, and cancelling their appointments from the record. Every value is invented.
 */
@IntegrationTest
@AutoConfigureMockMvc
class DeactivatedPatientsAppointmentsApiTests {

    private static final String PATIENTS = "/api/v1/clinic/patients/";
    private static final String LIST = PATIENTS + "deactivated-with-appointments";
    private static final String COUNT = LIST + "/count";
    private static final List<UUID> NOT_ADMINS = List.of(RECEPTIONIST, DENTIST, HYGIENIST, BILLING);

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private WebApplicationContext context;

    private AgendaFixture agenda;

    /** The days booked so far: each appointment has one of its own. */
    private int days;

    @BeforeEach
    void seed() throws SQLException {
        agenda = new AgendaFixture(mvc, context);
        agenda.seed();
        days = 0;
    }

    @AfterEach
    void deleteData() throws SQLException {
        agenda.delete();
    }

    // Who is in the list

    @Test
    void onlyDeactivatedPatientsWithAppointmentsToComeAreCountedAndListed() throws SQLException {
        UUID twice = deactivated(10, "Alba", "Pruebas");
        left(twice);
        agenda.through(left(twice), "CONFIRMED");
        // It has begun and not ended: still one to come.
        UUID begun = deactivated(11, "Bruno", "Pruebas");
        AgendaFixture.startAt(left(begun), NOW.minus(Duration.ofMinutes(10)));
        // None of these has any to come.
        deactivated(12, "Sin", "Citas");
        UUID others = deactivated(13, "Con", "Pasadas");
        AgendaFixture.startAt(left(others), NOW.minus(Duration.ofDays(1)));
        agenda.through(left(others), "CANCELLED");
        AgendaFixture.forceStatus(left(others), "ARRIVED");
        AgendaFixture.forceStatus(left(others), "NO_SHOW");
        AgendaFixture.forceStatus(left(others), "FULFILLED");
        // In use.
        agenda.booked(agenda.booking(nextDay()));

        MvcTestResult list = get(LIST, ADMIN, CLINIC_A);

        assertThat(count(ADMIN, CLINIC_A)).isEqualTo(2);
        assertThat(ids(list)).containsExactly(twice.toString(), begun.toString());
        assertThat(AgendaFixture.<List<Integer>>read(list, "$.content[*].upcomingAppointments"))
                .containsExactly(2, 1);
        assertThat(AgendaFixture.<Integer>read(list, "$.page.totalElements")).isEqualTo(2);
        assertThat(AgendaFixture.<Map<String, Object>>read(list, "$.content[0]"))
                .containsOnlyKeys("id", "recordNumber", "givenName", "familyName", "upcomingAppointments");
    }

    @Test
    void withNobodyTheCountIsZeroAndTheListEmpty() {
        assertThat(count(ADMIN, CLINIC_A)).isZero();
        assertThat(ids(get(LIST, ADMIN, CLINIC_A))).isEmpty();
    }

    /** Nobody is told of a blocked patient, not even by a number (M04-T08). */
    @Test
    void aBlockedPatientIsNeitherCountedNorListed() throws SQLException {
        UUID visible = deactivated(10, "Alba", "Pruebas");
        left(visible);
        UUID blocked = agenda.addPatient(11, "Bruno", "Bloqueado");
        AgendaFixture.admittedLongAgo(blocked);
        assertThat(agenda.block(blocked)).hasStatusOk();
        String appointment = left(blocked);

        assertThat(count(ADMIN, CLINIC_A)).isEqualTo(1);
        MvcTestResult list = get(LIST, ADMIN, CLINIC_A);
        assertThat(ids(list)).containsExactly(visible.toString());
        assertThat(AgendaFixture.<Integer>read(list, "$.page.totalElements")).isEqualTo(1);
        assertThat(cancel(blocked, ADMIN, CLINIC_A, List.of(Map.of("id", appointment, "version", 0))))
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    /** Equal names on purpose: only a fixed last criterion keeps the pages from repeating or losing anyone. */
    @Test
    void thePagesHaveEveryoneOnceAndTheRightTotals() throws SQLException {
        List<String> all = new ArrayList<>();
        for (int n = 0; n < 7; n++) {
            UUID patient = deactivated(10 + n, "Alba", "Igual");
            left(patient);
            all.add(patient.toString());
        }

        List<String> paged = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            MvcTestResult result = get(LIST + "?size=3&page=" + page, ADMIN, CLINIC_A);
            assertThat(AgendaFixture.<Integer>read(result, "$.page.totalElements"))
                    .isEqualTo(7);
            assertThat(AgendaFixture.<Integer>read(result, "$.page.totalPages")).isEqualTo(3);
            paged.addAll(ids(result));
        }

        assertThat(paged).containsExactlyInAnyOrderElementsOf(all).isSorted();
        assertThat(get(LIST + "?sort=nationalId", ADMIN, CLINIC_A)).hasStatus(HttpStatus.BAD_REQUEST);
    }

    // Who may ask

    @Test
    void onlyTheAdministratorAsks() throws SQLException {
        UUID patient = deactivated(10, "Alba", "Pruebas");
        String appointment = left(patient);
        for (UUID user : NOT_ADMINS) {
            assertForbidden(get(COUNT, user, CLINIC_A));
            assertForbidden(get(LIST, user, CLINIC_A));
            assertForbidden(cancel(patient, user, CLINIC_A, List.of(Map.of("id", appointment, "version", 0))));
        }
        assertThat(status(appointment)).isEqualTo("SCHEDULED");
    }

    @Test
    void anotherClinicNeitherCountsNorSeesNorCancelsThem() throws SQLException {
        UUID patient = deactivated(10, "Alba", "Pruebas");
        String appointment = left(patient);

        assertThat(count(ADMIN_B, CLINIC_B)).isZero();
        assertThat(ids(get(LIST, ADMIN_B, CLINIC_B))).isEmpty();
        assertThat(cancel(patient, ADMIN_B, CLINIC_B, List.of(Map.of("id", appointment, "version", 0))))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertForbidden(get(COUNT, ADMIN_B, CLINIC_A));
        assertThat(status(appointment)).isEqualTo("SCHEDULED");
    }

    /** The list is a read of patients, one entry each time, and a denied one too; the number alone is not. */
    @Test
    void theListIsAuditedAndTheCountIsNot() throws SQLException {
        left(deactivated(10, "Alba", "Pruebas"));
        int admin = listReads(ADMIN).size();
        int receptionist = listReads(RECEPTIONIST).size();

        MvcTestResult counted = get(COUNT, ADMIN, CLINIC_A);
        assertThat(counted).hasStatusOk();
        assertThat(AgendaFixture.<Map<String, Object>>read(counted, "$")).containsOnlyKeys("total");
        assertThat(listReads(ADMIN)).hasSize(admin);

        assertThat(get(LIST, ADMIN, CLINIC_A)).hasStatusOk();
        assertThat(listReads(ADMIN)).hasSize(admin + 1).last().isEqualTo("SUCCESS");
        assertForbidden(get(LIST, RECEPTIONIST, CLINIC_A));
        assertThat(listReads(RECEPTIONIST)).hasSize(receptionist + 1).last().isEqualTo("DENIED");
    }

    // Cancelling from the record

    @Test
    void cancellingFromTheRecordCancelsWhatIsToComeAndNothingElse() throws SQLException {
        UUID patient = deactivated(10, "Alba", "Pruebas");
        String scheduled = left(patient);
        String confirmed = left(patient);
        agenda.through(confirmed, "CONFIRMED");
        String underWay = left(patient);
        AgendaFixture.forceStatus(underWay, "ARRIVED");
        String unclosed = left(patient);
        AgendaFixture.startAt(unclosed, NOW.minus(Duration.ofDays(1)));
        String ofAnother = left(deactivated(11, "Bruno", "Pruebas"));

        assertThat(cancel(patient, ADMIN, CLINIC_A, seen(patient))).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(status(scheduled)).isEqualTo("CANCELLED");
        assertThat(status(confirmed)).isEqualTo("CANCELLED");
        assertThat(status(underWay)).isEqualTo("ARRIVED");
        assertThat(status(unclosed)).isEqualTo("SCHEDULED");
        assertThat(status(ofAnother)).isEqualTo("SCHEDULED");
        // As the deactivation would have: whoever writes to patients tells it from the agenda.
        assertThat(AgendaFixture.<List<String>>read(
                        agenda.get("/" + scheduled + "/status-history"), "$[*].cancellationOrigin"))
                .containsExactly(null, "PATIENT_DEACTIVATION");
        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(scheduled)))
                .extracting(StoredEntry::action, StoredEntry::actorId)
                .contains(tuple("UPDATE", ADMIN));
        // Only the other patient is left.
        assertThat(count(ADMIN, CLINIC_A)).isEqualTo(1);
    }

    @Test
    void ifTheAppointmentsChangedSinceTheyWereShownNothingIsCancelled() throws SQLException {
        UUID patient = deactivated(10, "Alba", "Pruebas");
        String first = left(patient);
        List<Map<String, Object>> seen = seen(patient);
        String second = left(patient);

        assertConflict(cancel(patient, ADMIN, CLINIC_A, seen), "patient-appointments-changed");
        assertConflict(cancel(patient, ADMIN, CLINIC_A, List.of()), "patient-appointments-changed");
        List<Map<String, Object>> both = seen(patient);
        assertThat(agenda.assignRoom(first, 0, agenda.otherRoom)).hasStatusOk();
        assertConflict(cancel(patient, ADMIN, CLINIC_A, both), "patient-appointments-changed");

        assertThat(status(first)).isEqualTo("SCHEDULED");
        assertThat(status(second)).isEqualTo("SCHEDULED");
    }

    /** Someone else reactivated them: their appointments are good again. */
    @Test
    void theAppointmentsOfAPatientInUseAreNotCancelledFromTheRecord() throws SQLException {
        UUID patient = deactivated(10, "Alba", "Pruebas");
        String appointment = left(patient);
        List<Map<String, Object>> seen = seen(patient);
        assertThat(agenda.reactivate(patient)).hasStatusOk();

        assertConflict(cancel(patient, ADMIN, CLINIC_A, seen), "patient-status-conflict");

        assertThat(status(appointment)).isEqualTo("SCHEDULED");
        assertThat(count(ADMIN, CLINIC_A)).isZero();
    }

    @Test
    void theRequestSaysWhichAppointmentsWereShown() throws SQLException {
        UUID patient = deactivated(10, "Alba", "Pruebas");
        left(patient);
        String path = PATIENTS + patient + "/pending-appointments/cancellation";
        for (Map<String, Object> body :
                List.<Map<String, Object>>of(Map.of(), Map.of("appointments", List.of(Map.of("version", 0))))) {
            assertThat(agenda.sendTo(HttpMethod.POST, path, ADMIN, CLINIC_A, body))
                    .hasStatus(HttpStatus.BAD_REQUEST);
        }
    }

    // Data

    private UUID deactivated(int recordNumber, String givenName, String familyName) {
        UUID patient = agenda.addPatient(recordNumber, givenName, familyName);
        agenda.deactivatePatient(patient);
        return patient;
    }

    /** An appointment that the deactivated patient still has, on a day of its own. */
    private String left(UUID patient) throws SQLException {
        String appointment = agenda.booked(agenda.booking(nextDay()));
        AgendaFixture.giveTo(appointment, patient);
        return appointment;
    }

    private Instant nextDay() {
        return TEN.plus(Duration.ofDays(++days));
    }

    /** What the administrator is shown in the record, as the request sends it back. */
    private List<Map<String, Object>> seen(UUID patient) {
        return AgendaFixture.<List<Map<String, Object>>>read(agenda.pending(patient, ADMIN, CLINIC_A), "$.upcoming")
                .stream()
                .map(appointment -> Map.of("id", appointment.get("id"), "version", appointment.get("version")))
                .toList();
    }

    private MvcTestResult cancel(UUID patient, UUID user, UUID clinic, List<Map<String, Object>> seen) {
        return agenda.cancelLeft(patient, user, clinic, seen);
    }

    private MvcTestResult get(String path, UUID user, UUID clinic) {
        return agenda.sendTo(HttpMethod.GET, path, user, clinic, null);
    }

    private int count(UUID user, UUID clinic) {
        return read(get(COUNT, user, clinic), "$.total");
    }

    private static List<String> ids(MvcTestResult list) {
        return read(list, "$.content[*].id");
    }

    private String status(String appointment) {
        return read(agenda.get("/" + appointment), "$.status");
    }

    /** The outcomes of the reads of lists of patients: the audit log is never emptied. */
    private static List<String> listReads(UUID user) throws SQLException {
        return AuditLogDatabase.entries(CLINIC_A, CLINIC_A).stream()
                .filter(entry -> entry.entityType().equals("PATIENT") && user.equals(entry.actorId()))
                .map(StoredEntry::outcome)
                .toList();
    }
}
