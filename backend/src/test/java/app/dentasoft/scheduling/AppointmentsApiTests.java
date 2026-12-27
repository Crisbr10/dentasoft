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
import static app.dentasoft.scheduling.AgendaFixture.special;
import static app.dentasoft.scheduling.AgendaFixture.startAt;
import static app.dentasoft.scheduling.AgendaFixture.text;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import app.dentasoft.IntegrationTest;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * The appointments API (M06-T02), with real tokens and the active clinic checked on every request: giving, reading,
 * listing and counting appointments, their statuses, roles, clinics and audit. Overlaps are in {@link
 * AppointmentOverlapsApiTests}.
 */
@IntegrationTest
@AutoConfigureMockMvc
class AppointmentsApiTests {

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

    // Giving and moving

    @Test
    void anAppointmentIsGivenAndRead() throws SQLException {
        Map<String, Object> body = agenda.booking(TEN);
        body.put("reason", "  Motivo inventado Okapi ");
        body.put("notes", " ");

        MvcTestResult created = agenda.book(body);

        assertThat(created).hasStatus(HttpStatus.CREATED);
        String id = read(created, "$.id");
        assertThat(created).headers().hasValue("Location", AgendaFixture.PATH + "/" + id);
        assertThat(agenda.get("/" + id)).hasStatus(HttpStatus.OK).bodyJson().isStrictlyEqualTo("""
                        {"id": "%s", "patientId": "%s", "practitionerRoleId": "%s", "locationId": "%s",
                         "startsAt": "2030-03-04T10:00:00Z", "endsAt": "2030-03-04T10:30:00Z",
                         "status": "SCHEDULED", "visitType": "CHECK_UP", "reason": "Motivo inventado Okapi",
                         "notes": null, "specialCase": null, "version": 0}""".formatted(
                        id, agenda.patient, agenda.practitioner, agenda.room));
        assertThat(TenancyTestDatabase.storedRow("appointment", CLINIC_A, UUID.fromString(id))
                        .orElseThrow())
                .doesNotContain("Okapi");
    }

    @ParameterizedTest
    @CsvSource({
        "2030-03-04T10:00:00Z, 2030-03-04T10:00:00Z",
        "2030-03-04T10:00:00Z, 2030-03-04T09:00:00Z",
        "2030-03-04T10:00:00Z, 2030-03-04T22:00:01Z",
        "+999999999-01-01T10:00:00Z, +999999999-01-01T11:00:00Z",
        "0203-03-04T10:00:00Z, 0203-03-04T11:00:00Z",
        "1999-12-31T23:59:59Z, 2000-01-01T01:00:00Z",
        "2099-12-31T23:00:00Z, 2100-01-01T00:00:01Z"
    })
    void anInvalidIntervalIsABadRequest(String startsAt, String endsAt) {
        Map<String, Object> body = with(agenda.booking(TEN), "startsAt", startsAt);

        assertThat(agenda.book(with(body, "endsAt", endsAt)))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("Horario de la cita no válido");
    }

    @ParameterizedTest
    @CsvSource({"2000-01-01T00:00:00Z, 2000-01-01T01:00:00Z", "2099-12-31T23:00:00Z, 2100-01-01T00:00:00Z"})
    void theFirstAndTheLastIntervalAreValid(String startsAt, String endsAt) {
        Map<String, Object> body = with(agenda.booking(TEN), "startsAt", startsAt);

        assertThat(agenda.book(with(body, "endsAt", endsAt))).hasStatus(HttpStatus.CREATED);
    }

    @Test
    void whatIsMissingIsNamed() {
        MvcTestResult refused = agenda.book(Map.of());

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(AgendaFixture.<List<String>>read(refused, "$.errors[*].field"))
                .containsExactlyInAnyOrder("patientId", "practitionerRoleId", "startsAt", "endsAt", "visitType");
    }

    @ParameterizedTest
    @CsvSource({"reason, 500", "notes, 2000", "specialCase.reason, 500"})
    void textsHaveALimitAndOnlyKeepLineBreaks(String field, int max) {
        String longest = "a\n" + "ñ".repeat(max - 2);

        MvcTestResult created = agenda.book(withText(field, longest));
        assertThat(created).as(text(created)).hasStatus(HttpStatus.CREATED);
        assertThat(AgendaFixture.<String>read(created, "$." + field)).isEqualTo(longest);
        for (String invalid : List.of(longest + "a", "a\u0007b")) {
            MvcTestResult refused = agenda.book(withText(field, invalid));
            assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
            assertThat(AgendaFixture.<List<String>>read(refused, "$.errors[*].field"))
                    .containsExactly(field);
        }
    }

    private Map<String, Object> withText(String field, String text) {
        Map<String, Object> body = agenda.booking(TEN);
        return field.equals("specialCase.reason")
                ? with(body, "specialCase", Map.of("reason", text))
                : with(body, field, text);
    }

    @ParameterizedTest
    @CsvSource(
            value = {
                "POST, /move, null",
                "POST, /move, -1",
                "PUT, /location, null",
                "PUT, /location, -1",
                "POST, /status, null",
                "POST, /status, -1"
            },
            nullValues = "null")
    void everyChangeNeedsTheVersionItWasMadeOn(String method, String path, @Nullable Integer version) {
        String id = agenda.booked(agenda.booking(TEN));
        Map<String, Object> body = with(agenda.slot(TEN.plusSeconds(7200)), "version", version);
        if (path.equals("/status")) {
            body = with(new HashMap<>(Map.of("status", "CONFIRMED")), "version", version);
        } else if (path.equals("/location")) {
            body = with(new HashMap<>(), "version", version);
        }

        MvcTestResult refused = agenda.send(HttpMethod.valueOf(method), "/" + id + path, RECEPTIONIST, CLINIC_A, body);

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(AgendaFixture.<List<String>>read(refused, "$.errors[*].field"))
                .containsExactly("version");
    }

    /** Inactive or of another clinic is the same answer. What an appointment already has may be inactive. */
    @Test
    void newAppointmentsAreForPeopleAndRoomsInUse() {
        String existing = agenda.booked(agenda.booking(TEN));
        agenda.deactivatePractitioner(agenda.practitioner);
        agenda.deactivateRoom(agenda.room);

        assertConflict(agenda.book(agenda.booking(TEN.plusSeconds(7200))), "practitioner-unavailable");
        Map<String, Object> withOther = with(agenda.booking(TEN), "practitionerRoleId", agenda.otherPractitioner);
        assertConflict(agenda.book(withOther), "location-unavailable");
        assertConflict(
                agenda.book(with(agenda.booking(TEN), "practitionerRoleId", agenda.practitionerB)),
                "practitioner-unavailable");
        assertThat(agenda.book(with(with(withOther, "locationId", null), "patientId", agenda.patientB)))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(agenda.move(existing, 0, agenda.slot(TEN.plusSeconds(7200)))).hasStatus(HttpStatus.OK);
    }

    @Test
    void aChangeOnAnOldVersionIsRefused() {
        String id = agenda.booked(agenda.booking(TEN));
        assertThat(agenda.changeStatus(id, 0, "CONFIRMED")).hasStatus(HttpStatus.OK);

        assertConflict(agenda.changeStatus(id, 0, "CANCELLED"), "version-conflict");
        assertConflict(agenda.move(id, 0, agenda.slot(TEN.plusSeconds(7200))), "version-conflict");
        assertConflict(agenda.assignRoom(id, 0, null), "version-conflict");
    }

    // Statuses

    @Test
    void everyStatusLeavesItsRowInTheHistory() {
        String id = agenda.booked(agenda.booking(TEN));
        agenda.through(id, "CONFIRMED", "ARRIVED", "IN_PROGRESS", "FULFILLED");

        MvcTestResult history = agenda.get("/" + id + "/status-history");

        assertThat(AgendaFixture.<List<String>>read(history, "$[*].toStatus"))
                .containsExactly("SCHEDULED", "CONFIRMED", "ARRIVED", "IN_PROGRESS", "FULFILLED");
        assertThat(AgendaFixture.<List<String>>read(history, "$[*].fromStatus"))
                .containsExactly(null, "SCHEDULED", "CONFIRMED", "ARRIVED", "IN_PROGRESS");
        assertThat(AgendaFixture.<List<String>>read(history, "$[*].changedBy")).containsOnly(RECEPTIONIST.toString());
        assertConflict(agenda.changeStatus(id, 4, "CANCELLED"), "appointment-transition");
        assertConflict(agenda.move(id, 4, agenda.slot(TEN.plusSeconds(7200))), "appointment-not-movable");
        assertConflict(agenda.assignRoom(id, 4, null), "appointment-not-movable");
    }

    @Test
    void nobodyIsMissingBeforeTheAppointmentStarts() throws SQLException {
        String id = agenda.booked(agenda.booking(TEN));
        startAt(id, Instant.now().plus(Duration.ofMinutes(5)));
        assertConflict(agenda.changeStatus(id, 0, "NO_SHOW"), "appointment-not-started");

        startAt(id, Instant.now().minus(Duration.ofSeconds(5)));

        assertThat(agenda.changeStatus(id, 0, "NO_SHOW")).hasStatus(HttpStatus.OK);
    }

    /** Its slot was free meanwhile: it comes back only over the same checks as a new one. */
    @Test
    void aLatePatientComesBackIfTheSlotIsFreeOrAsASpecialCase() throws SQLException {
        Instant now = Instant.now();
        String late = agenda.booked(agenda.booking(TEN));
        startAt(late, now);
        agenda.through(late, "NO_SHOW");
        String replacement = agenda.booked(agenda.booking(now));

        assertConflict(agenda.changeStatus(late, 1, "ARRIVED"), "appointment-room-busy");
        assertThat(agenda.assignRoom(late, 1, null)).hasStatus(HttpStatus.OK);
        assertConflict(agenda.changeStatus(late, 2, "ARRIVED"), "appointment-practitioner-busy");
        MvcTestResult back = agenda.post("/" + late + "/status", special(arrival(2)));

        assertThat(back).hasStatus(HttpStatus.OK);
        assertThat(AgendaFixture.<String>read(back, "$.status")).isEqualTo("ARRIVED");
        assertThat(AgendaFixture.<String>read(back, "$.specialCase.reason")).isEqualTo("Motivo inventado Narval");
        // The one that took the slot still goes on as it was.
        assertThat(agenda.changeStatus(replacement, 0, "ARRIVED")).hasStatus(HttpStatus.OK);
    }

    @Test
    void aMissedAppointmentOfAnotherDayDoesNotComeBack() throws SQLException {
        String id = agenda.booked(agenda.booking(TEN));
        startAt(id, Instant.now().minus(Duration.ofHours(48)));
        agenda.through(id, "NO_SHOW");

        assertConflict(agenda.changeStatus(id, 1, "ARRIVED"), "appointment-another-day");
    }

    @Test
    void aSpecialCaseIsOnlyMarkedOnArrival() {
        String id = agenda.booked(agenda.booking(TEN));

        assertThat(agenda.post("/" + id + "/status", special(with(arrival(0), "status", "CONFIRMED"))))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    // Lists and counts

    @Test
    void theListIsFilteredSortedAndPaged() {
        UUID otherPatient = agenda.addPatient(2);
        String first = agenda.booked(agenda.booking(TEN));
        Map<String, Object> secondBody = agenda.booking(TEN.plusSeconds(3600));
        secondBody.put("practitionerRoleId", agenda.otherPractitioner);
        secondBody.put("locationId", agenda.otherRoom);
        secondBody.put("patientId", otherPatient);
        secondBody.put("visitType", "FIRST_VISIT");
        String second = agenda.booked(secondBody);
        String third = agenda.booked(with(agenda.booking(TEN.plusSeconds(86400)), "locationId", null));
        agenda.through(third, "CONFIRMED");

        assertThat(listed("")).containsExactly(first, second, third);
        assertThat(listed("?sort=startsAt,desc&size=2")).containsExactly(third, second);
        assertThat(listed("?size=2&page=1")).containsExactly(third);
        assertThat(listed("?practitionerRoleId=" + agenda.practitioner)).containsExactly(first, third);
        assertThat(listed("?locationId=" + agenda.otherRoom)).containsExactly(second);
        assertThat(listed("?patientId=" + otherPatient)).containsExactly(second);
        assertThat(listed("?status=CONFIRMED")).containsExactly(third);
        assertThat(listed("?visitType=FIRST_VISIT")).containsExactly(second);
        // The start counts and the end of the period does not.
        assertThat(listed("?from=2030-03-04T10:00:00Z&to=2030-03-04T11:00:00Z")).containsExactly(first);
        assertThat(listed("?from=2030-03-04T10:00:01Z&visitType=CHECK_UP")).containsExactly(third);
        assertThat(agenda.get("?sort=reason")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(agenda.get("?from=2030-03-04T10:00:00Z&to=2030-03-03T10:00:00Z"))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void theListHasNoClinicalTexts() {
        Map<String, Object> body = special(agenda.booking(TEN));
        body.put("reason", "Motivo inventado Okapi");
        body.put("notes", "Nota inventada Tapir");
        agenda.booked(body);

        MvcTestResult list = agenda.get("");

        assertThat(AgendaFixture.<Boolean>read(list, "$.content[0].specialCase"))
                .isTrue();
        assertThat(text(list)).doesNotContain("Okapi", "Tapir", "Narval", "reason", "notes");
    }

    /** The names, so the agenda says who comes, and nothing else of the patient (M06-T05). */
    @Test
    void theListNamesEachPatientAndNothingElseOfThem() {
        UUID other = agenda.addPatient(2, "Lucía", "Inventada Narval");
        agenda.booked(agenda.booking(TEN));
        agenda.booked(with(agenda.booking(TEN.plusSeconds(3600)), "patientId", other));

        for (UUID user : List.of(ADMIN, DENTIST, HYGIENIST, RECEPTIONIST)) {
            MvcTestResult list = agenda.send(HttpMethod.GET, "", user, CLINIC_A, null);

            assertThat(AgendaFixture.<Map<String, Object>>read(list, "$.content[0].patient"))
                    .containsExactlyInAnyOrderEntriesOf(
                            Map.of("givenName", "Paciente", "familyName", "Prueba", "deactivated", false));
            assertThat(AgendaFixture.<Map<String, Object>>read(list, "$.content[1].patient"))
                    .containsExactlyInAnyOrderEntriesOf(
                            Map.of("givenName", "Lucía", "familyName", "Inventada Narval", "deactivated", false));
        }
    }

    /** As in their record (ADR 0029): only the administrator knows who a deactivated patient is. */
    @Test
    void onlyTheAdministratorSeesTheNameOfADeactivatedPatient() {
        UUID gone = agenda.addPatient(2, "Lucía", "Inventada Narval");
        agenda.booked(with(agenda.booking(TEN), "patientId", gone));
        agenda.booked(agenda.booking(TEN.plusSeconds(3600)));
        agenda.deactivatePatient(gone);

        for (UUID user : List.of(DENTIST, HYGIENIST, RECEPTIONIST)) {
            MvcTestResult list = agenda.send(HttpMethod.GET, "", user, CLINIC_A, null);

            assertThat(text(list)).doesNotContain("Lucía", "Narval");
            Map<String, Object> patient = read(list, "$.content[0].patient");
            assertThat(patient).containsEntry("deactivated", true);
            assertThat(patient.get("givenName")).isNull();
            assertThat(patient.get("familyName")).isNull();
            assertThat(AgendaFixture.<String>read(list, "$.content[1].patient.givenName"))
                    .isEqualTo("Paciente");
        }
        assertThat(AgendaFixture.<Map<String, Object>>read(
                        agenda.send(HttpMethod.GET, "", ADMIN, CLINIC_A, null), "$.content[0].patient"))
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of("givenName", "Lucía", "familyName", "Inventada Narval", "deactivated", true));
    }

    @Test
    void theCountsAreByVisitTypeAndStatus() {
        agenda.booked(with(agenda.booking(TEN), "visitType", "FIRST_VISIT"));
        agenda.booked(with(agenda.booking(TEN.plusSeconds(3600)), "visitType", "FIRST_VISIT"));
        String cancelled = agenda.booked(agenda.booking(TEN.plusSeconds(7200)));
        agenda.through(cancelled, "CANCELLED");
        agenda.booked(agenda.booking(TEN.plus(Duration.ofDays(7))));

        MvcTestResult counts = agenda.get("/counts?from=2030-03-04T00:00:00Z&to=2030-03-11T00:00:00Z");

        assertThat(counts).hasStatus(HttpStatus.OK).bodyJson().isStrictlyEqualTo("""
                        [{"visitType": "CHECK_UP", "status": "CANCELLED", "count": 1},
                         {"visitType": "FIRST_VISIT", "status": "SCHEDULED", "count": 2}]""");
        assertThat(agenda.get("/counts?from=2030-03-04T00:00:00Z")).hasStatus(HttpStatus.BAD_REQUEST);
    }

    // Roles and clinics

    /** Every role that works with the agenda does all of it, special cases included; billing, nothing. */
    @Test
    void everyRoleButBillingWorksWithTheAgenda() {
        Instant start = TEN;
        for (UUID user : List.of(ADMIN, DENTIST, HYGIENIST, RECEPTIONIST)) {
            start = start.plus(Duration.ofHours(1));
            MvcTestResult created = agenda.send(HttpMethod.POST, "", user, CLINIC_A, special(agenda.booking(start)));
            assertThat(created).hasStatus(HttpStatus.CREATED);
            String path = "/" + read(created, "$.id");
            assertThat(agenda.send(HttpMethod.GET, path, user, CLINIC_A, null)).hasStatus(HttpStatus.OK);
            assertThat(agenda.send(HttpMethod.GET, "", user, CLINIC_A, null)).hasStatus(HttpStatus.OK);
        }
        String id = agenda.booked(agenda.booking(TEN));

        assertAllRefused(id, BILLING, CLINIC_A, HttpStatus.FORBIDDEN);
        assertForbidden(agenda.send(HttpMethod.GET, "", BILLING, CLINIC_A, null));
        assertForbidden(agenda.send(HttpMethod.POST, "", BILLING, CLINIC_A, agenda.booking(start)));
        assertForbidden(agenda.send(
                HttpMethod.GET, "/counts?from=2030-03-04T00:00:00Z&to=2030-03-11T00:00:00Z", BILLING, CLINIC_A, null));
    }

    @Test
    void anotherClinicSeesAndChangesNothing() throws SQLException {
        String id = agenda.booked(special(agenda.booking(TEN)));
        String stored = TenancyTestDatabase.storedRow("appointment", CLINIC_A, UUID.fromString(id))
                .orElseThrow();

        assertAllRefused(id, RECEPTIONIST_B, CLINIC_B, HttpStatus.NOT_FOUND);
        assertThat(AgendaFixture.<List<?>>read(
                        agenda.send(HttpMethod.GET, "", RECEPTIONIST_B, CLINIC_B, null), "$.content"))
                .isEmpty();
        assertThat(text(agenda.send(
                        HttpMethod.GET,
                        "/counts?from=2030-03-04T00:00:00Z&to=2030-03-11T00:00:00Z",
                        RECEPTIONIST_B,
                        CLINIC_B,
                        null)))
                .isEqualTo("[]");
        // Clinic B's agenda does not hear of clinic A's: the same time is free there.
        Map<String, Object> own = agenda.booking(TEN);
        own.put("patientId", agenda.patientB);
        own.put("practitionerRoleId", agenda.practitionerB);
        own.put("locationId", null);
        assertThat(agenda.send(HttpMethod.POST, "", RECEPTIONIST_B, CLINIC_B, own))
                .hasStatus(HttpStatus.CREATED);
        assertThat(TenancyTestDatabase.storedRow("appointment", CLINIC_A, UUID.fromString(id)))
                .contains(stored);
    }

    @Test
    void readsAndChangesAreAudited() throws SQLException {
        String id = agenda.booked(agenda.booking(TEN));
        agenda.through(id, "CONFIRMED");
        agenda.get("/" + id);
        agenda.send(HttpMethod.GET, "/" + id, BILLING, CLINIC_A, null);
        agenda.send(HttpMethod.GET, "/" + id + "/special-case", BILLING, CLINIC_A, null);
        agenda.get("");

        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(id)))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::outcome, StoredEntry::actorId)
                .containsExactlyInAnyOrder(
                        tuple("CREATE", "APPOINTMENT", "SUCCESS", RECEPTIONIST),
                        tuple("UPDATE", "APPOINTMENT", "SUCCESS", RECEPTIONIST),
                        tuple("READ", "APPOINTMENT", "SUCCESS", RECEPTIONIST),
                        tuple("READ", "APPOINTMENT", "DENIED", BILLING),
                        tuple("READ", "APPOINTMENT", "DENIED", BILLING));
        assertThat(AuditLogDatabase.entries(CLINIC_A, CLINIC_A))
                .extracting(StoredEntry::action, StoredEntry::entityType)
                .contains(tuple("READ", "APPOINTMENT"));
    }

    private void assertAllRefused(String id, UUID user, UUID clinic, HttpStatus status) {
        assertThat(agenda.send(HttpMethod.GET, "/" + id, user, clinic, null)).hasStatus(status);
        assertThat(agenda.send(HttpMethod.GET, "/" + id + "/status-history", user, clinic, null))
                .hasStatus(status);
        assertThat(agenda.send(HttpMethod.GET, "/" + id + "/special-case", user, clinic, null))
                .hasStatus(status);
        assertThat(agenda.send(HttpMethod.POST, "/" + id + "/move", user, clinic, with(agenda.slot(TEN), "version", 0)))
                .hasStatus(status);
        assertThat(agenda.send(HttpMethod.PUT, "/" + id + "/location", user, clinic, Map.of("version", 0)))
                .hasStatus(status);
        assertThat(agenda.send(HttpMethod.POST, "/" + id + "/status", user, clinic, arrival(0)))
                .hasStatus(status);
    }

    private static Map<String, Object> arrival(int version) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("status", "ARRIVED");
        body.put("version", version);
        return body;
    }

    private List<String> listed(String query) {
        MvcTestResult result = agenda.get(query);
        assertThat(result).as(query).hasStatus(HttpStatus.OK);
        return read(result, "$.content[*].id");
    }
}
