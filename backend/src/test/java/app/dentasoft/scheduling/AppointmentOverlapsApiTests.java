package app.dentasoft.scheduling;

import static app.dentasoft.scheduling.AgendaFixture.CLINIC_A;
import static app.dentasoft.scheduling.AgendaFixture.DENTIST;
import static app.dentasoft.scheduling.AgendaFixture.RECEPTIONIST;
import static app.dentasoft.scheduling.AgendaFixture.TEN;
import static app.dentasoft.scheduling.AgendaFixture.assertConflict;
import static app.dentasoft.scheduling.AgendaFixture.read;
import static app.dentasoft.scheduling.AgendaFixture.special;
import static app.dentasoft.scheduling.AgendaFixture.text;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.FakeKeycloak;
import app.dentasoft.IntegrationTest;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * Which appointments may overlap (M06-T02, ADR 0038): never in a room, and with the same practitioner only as a special
 * case, with its reason.
 */
@IntegrationTest
@AutoConfigureMockMvc
class AppointmentOverlapsApiTests {

    private static final String PRACTITIONER_BUSY = "appointment-practitioner-busy";
    private static final String ROOM_BUSY = "appointment-room-busy";
    private static final Instant QUARTER_PAST = TEN.plus(Duration.ofMinutes(15));
    private static final Instant NOON = TEN.plus(Duration.ofHours(2));

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private FakeKeycloak keycloak;

    private AgendaFixture agenda;

    @BeforeEach
    void seed() throws SQLException {
        keycloak.reset();
        agenda = new AgendaFixture(mvc, context);
        agenda.seed();
    }

    @AfterEach
    void deleteData() throws SQLException {
        agenda.delete();
    }

    /** The whole body: nothing of the other appointment is in it. */
    @Test
    void anOverlapOfThePractitionerIsRefusedAndMayBeMarked() {
        agenda.booked(with(agenda.booking(TEN), "reason", "Motivo inventado Okapi"));

        MvcTestResult refused = agenda.book(with(agenda.booking(QUARTER_PAST), "locationId", agenda.otherRoom));

        assertThat(refused)
                .hasStatus(HttpStatus.CONFLICT)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .isStrictlyEqualTo("""
                        {
                          "type": "urn:dentasoft:problem:appointment-practitioner-busy",
                          "title": "Franja ocupada",
                          "status": 409,
                          "detail": "El profesional ya tiene una cita en esa franja. Elige otra hora u otro profesional, o marca la cita como caso especial."
                        }""");
    }

    @Test
    void aSpecialCaseOverlapsThePractitionerAndSaysWhyWhoAndWhen() throws SQLException {
        agenda.booked(agenda.booking(TEN));
        Instant before = Instant.now();

        MvcTestResult booked = agenda.book(special(with(agenda.booking(QUARTER_PAST), "locationId", agenda.otherRoom)));

        assertThat(booked).hasStatus(HttpStatus.CREATED);
        assertThat(AgendaFixture.<String>read(booked, "$.specialCase.reason")).isEqualTo("Motivo inventado Narval");
        assertThat(AgendaFixture.<String>read(booked, "$.specialCase.markedBy")).isEqualTo(RECEPTIONIST.toString());
        assertThat(Instant.parse(read(booked, "$.specialCase.markedAt")))
                .isBetween(before.minusSeconds(1), Instant.now());
        UUID id = UUID.fromString(read(booked, "$.id"));
        assertThat(TenancyTestDatabase.storedRow("appointment", CLINIC_A, id).orElseThrow())
                .doesNotContain("Narval");
        assertThat(subtypes(id)).containsExactly("APPOINTMENT_SPECIAL_CASE_MARKED");
        assertThat(AuditLogDatabase.actions(CLINIC_A, id)).containsExactlyInAnyOrder("CREATE", "UPDATE");
    }

    /** Whoever works with the agenda sees who marked it by name, and nothing else of them nor of the appointment. */
    @Test
    void theMarkOfASpecialCaseIsReadWithTheNameOfWhoMarkedIt() throws SQLException {
        UUID marker = keycloak.addUser("recepcion@clinica-a.test", "Recepción", "Pruebas", true, List.of());
        IdentityTestDatabase.insertUser(marker);
        try {
            IdentityTestDatabase.insertMembership(CLINIC_A, marker, ClinicRole.RECEPCION, true);
            Map<String, Object> body = with(special(agenda.booking(TEN)), "notes", "Nota inventada Okapi");
            MvcTestResult booked = agenda.send(HttpMethod.POST, "", marker, CLINIC_A, body);
            assertThat(booked).hasStatus(HttpStatus.CREATED);
            String id = read(booked, "$.id");

            MvcTestResult mark = agenda.send(HttpMethod.GET, "/" + id + "/special-case", DENTIST, CLINIC_A, null);

            assertThat(mark).hasStatus(HttpStatus.OK).bodyJson().isStrictlyEqualTo("""
                            {"reason": "Motivo inventado Narval", "markedByName": "Recepción Pruebas", "markedAt": "%s"}""".formatted(
                            AgendaFixture.<String>read(booked, "$.specialCase.markedAt")));
            assertThat(AuditLogDatabase.actions(CLINIC_A, UUID.fromString(id))).contains("READ");
        } finally {
            agenda.delete();
            IdentityTestDatabase.deleteUsers(List.of(marker));
        }
    }

    @Test
    void theMarkIsReadWithoutTheNameIfKeycloakFails() throws SQLException {
        UUID marker = keycloak.addUser("recepcion@clinica-a.test", "Recepción", "Pruebas", true, List.of());
        IdentityTestDatabase.insertUser(marker);
        try {
            IdentityTestDatabase.insertMembership(CLINIC_A, marker, ClinicRole.RECEPCION, true);
            MvcTestResult booked = agenda.send(HttpMethod.POST, "", marker, CLINIC_A, special(agenda.booking(TEN)));
            assertThat(booked).hasStatus(HttpStatus.CREATED);
            String path = "/" + read(booked, "$.id") + "/special-case";
            keycloak.failNext("GET", "/users", 503);

            MvcTestResult mark = agenda.get(path);

            assertThat(mark).hasStatus(HttpStatus.OK);
            assertThat(AgendaFixture.<String>read(mark, "$.reason")).isEqualTo("Motivo inventado Narval");
            assertThat(AgendaFixture.<Object>read(mark, "$.markedByName")).isNull();
            // It was the failure, and not an unknown user: the next reading has the name.
            assertThat(AgendaFixture.<String>read(agenda.get(path), "$.markedByName"))
                    .isEqualTo("Recepción Pruebas");
        } finally {
            agenda.delete();
            IdentityTestDatabase.deleteUsers(List.of(marker));
        }
    }

    @Test
    void anOrdinaryAppointmentHasNoMarkToRead() {
        String id = agenda.booked(agenda.booking(TEN));

        assertThat(agenda.get("/" + id + "/special-case"))
                .hasStatus(HttpStatus.NOT_FOUND)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("La cita no es un caso especial");
    }

    @Test
    void aSpecialCaseNeverOverlapsInTheRoom() {
        agenda.booked(agenda.booking(TEN));

        assertConflict(
                agenda.book(
                        special(with(agenda.booking(QUARTER_PAST), "practitionerRoleId", agenda.otherPractitioner))),
                ROOM_BUSY);
        // Both at once: marking it would not be enough, so it says the room.
        assertConflict(agenda.book(agenda.booking(QUARTER_PAST)), ROOM_BUSY);
        assertConflict(agenda.book(special(agenda.booking(QUARTER_PAST))), ROOM_BUSY);
    }

    /** The database ignores the marked ones: only the application refuses this. */
    @Test
    void anAppointmentThatOverlapsOnlyASpecialCaseMustBeMarkedToo() {
        agenda.booked(special(agenda.booking(TEN)));
        Map<String, Object> third = with(agenda.booking(QUARTER_PAST), "locationId", agenda.otherRoom);

        assertConflict(agenda.book(third), PRACTITIONER_BUSY);
        String elsewhere = agenda.booked(with(agenda.booking(NOON), "locationId", agenda.otherRoom));
        assertConflict(
                agenda.move(elsewhere, 0, with(agenda.slot(QUARTER_PAST), "locationId", agenda.otherRoom)),
                PRACTITIONER_BUSY);

        assertThat(agenda.book(special(third))).hasStatus(HttpStatus.CREATED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"\"", "\"   \""})
    void aSpecialCaseNeedsItsReason(String reason) throws SQLException {
        Map<String, Object> marked = new java.util.HashMap<>();
        marked.put("reason", reason.equals("null") ? null : reason.substring(1, reason.length() - 1));

        MvcTestResult refused = agenda.book(with(agenda.booking(TEN), "specialCase", marked));

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(AgendaFixture.<List<String>>read(refused, "$.errors[*].field"))
                .containsExactly("specialCase.reason");
        assertThat(TenancyTestDatabase.countRows("appointment", CLINIC_A)).isZero();
    }

    /** Its time, its length or its practitioner: any of them clears the mark, and the audit log says so. */
    @Test
    void movingASpecialCaseClearsItsMark() throws SQLException {
        String later = agenda.booked(special(agenda.booking(TEN)));
        String longer = agenda.booked(special(agenda.booking(NOON)));
        String withAnother = agenda.booked(special(agenda.booking(NOON.plus(Duration.ofHours(2)))));

        MvcTestResult moved = agenda.move(later, 0, agenda.slot(QUARTER_PAST));
        MvcTestResult lengthened =
                agenda.move(longer, 0, with(agenda.slot(NOON), "endsAt", NOON.plus(Duration.ofHours(1))));
        MvcTestResult given = agenda.move(
                withAnother,
                0,
                with(agenda.slot(NOON.plus(Duration.ofHours(2))), "practitionerRoleId", agenda.otherPractitioner));

        for (MvcTestResult result : List.of(moved, lengthened, given)) {
            assertThat(result).hasStatus(HttpStatus.OK);
            assertThat(AgendaFixture.<Object>read(result, "$.specialCase")).isNull();
        }
        assertThat(subtypes(UUID.fromString(later)))
                .containsExactly("APPOINTMENT_SPECIAL_CASE_MARKED", "APPOINTMENT_SPECIAL_CASE_CLEARED");
        // One entry for the move, not a second one without its subtype.
        assertThat(AuditLogDatabase.actions(CLINIC_A, UUID.fromString(later)))
                .containsExactlyInAnyOrder("CREATE", "UPDATE", "UPDATE");
    }

    @Test
    void movingASpecialCaseOverAnotherAppointmentNeedsItsReasonAgain() throws SQLException {
        agenda.booked(with(agenda.booking(TEN), "locationId", null));
        String marked = agenda.booked(special(agenda.booking(TEN)));

        assertConflict(agenda.move(marked, 0, agenda.slot(QUARTER_PAST)), PRACTITIONER_BUSY);
        MvcTestResult confirmed = agenda.move(
                marked, 0, with(agenda.slot(QUARTER_PAST), "specialCase", Map.of("reason", "Motivo inventado Tapir")));

        assertThat(confirmed).hasStatus(HttpStatus.OK);
        assertThat(AgendaFixture.<String>read(confirmed, "$.specialCase.reason"))
                .isEqualTo("Motivo inventado Tapir");
        assertThat(subtypes(UUID.fromString(marked)))
                .containsExactly("APPOINTMENT_SPECIAL_CASE_MARKED", "APPOINTMENT_SPECIAL_CASE_MARKED");
    }

    /** Only the room changes: nothing new to confirm, neither for the marked one nor for the one it overlaps. */
    @Test
    void anotherRoomAloneKeepsTheMarkAndAsksForNone() {
        String ordinary = agenda.booked(with(agenda.booking(TEN), "locationId", null));
        String marked = agenda.booked(special(agenda.booking(TEN)));

        MvcTestResult byMove = agenda.move(marked, 0, with(agenda.slot(TEN), "locationId", agenda.otherRoom));
        MvcTestResult byRoom = agenda.assignRoom(marked, 1, null);
        MvcTestResult ofTheOrdinary = agenda.move(ordinary, 0, with(agenda.slot(TEN), "locationId", agenda.otherRoom));

        assertThat(AgendaFixture.<String>read(byMove, "$.specialCase.reason")).isEqualTo("Motivo inventado Narval");
        assertThat(AgendaFixture.<String>read(byRoom, "$.specialCase.reason")).isEqualTo("Motivo inventado Narval");
        assertThat(ofTheOrdinary).as(text(ofTheOrdinary)).hasStatus(HttpStatus.OK);
    }

    /**
     * Whoever marked it, anyone works with it, and that is no new mark: saving it writes its reason again, encrypted
     * into another text, which the database must not take for a change.
     */
    @Test
    void anyoneWorksWithASpecialCaseAnotherUserMarked() throws SQLException {
        String marked = agenda.booked(special(agenda.booking(TEN)));
        Map<String, Object> room = new java.util.HashMap<>();
        room.put("locationId", agenda.otherRoom);
        room.put("version", 1);

        MvcTestResult arrived = agenda.send(
                HttpMethod.POST,
                "/" + marked + "/status",
                DENTIST,
                CLINIC_A,
                Map.of("status", "ARRIVED", "version", 0));
        MvcTestResult assigned = agenda.send(HttpMethod.PUT, "/" + marked + "/location", DENTIST, CLINIC_A, room);

        assertThat(arrived).as(text(arrived)).hasStatus(HttpStatus.OK);
        assertThat(assigned).as(text(assigned)).hasStatus(HttpStatus.OK);
        assertThat(AgendaFixture.<String>read(assigned, "$.specialCase.markedBy"))
                .isEqualTo(RECEPTIONIST.toString());
        assertThat(AgendaFixture.<String>read(assigned, "$.specialCase.reason")).isEqualTo("Motivo inventado Narval");
        assertThat(subtypes(UUID.fromString(marked))).containsExactly("APPOINTMENT_SPECIAL_CASE_MARKED");

        // Moving it clears the mark, and that is the dentist's change.
        Map<String, Object> slot = with(agenda.slot(QUARTER_PAST), "version", 2);
        MvcTestResult moved = agenda.send(HttpMethod.POST, "/" + marked + "/move", DENTIST, CLINIC_A, slot);
        assertThat(AgendaFixture.<Object>read(moved, "$.specialCase")).isNull();
        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(marked)))
                .filteredOn(entry -> entry.details() != null)
                .extracting(StoredEntry::actorId)
                .containsExactly(RECEPTIONIST, DENTIST);
    }

    /** Its reason is never dropped in silence: the change is refused whole. */
    @ParameterizedTest
    @ValueSource(strings = {"CANCELLED", "CONFIRMED"})
    void onlyAnArrivalIsMarkedWhenTheStatusChanges(String status) throws SQLException {
        String id = agenda.booked(agenda.booking(TEN));

        MvcTestResult refused = agenda.send(
                HttpMethod.POST,
                "/" + id + "/status",
                RECEPTIONIST,
                CLINIC_A,
                special(new java.util.HashMap<>(Map.of("status", status, "version", 0))));

        assertThat(refused).as(text(refused)).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(AuditLogDatabase.actions(CLINIC_A, UUID.fromString(id))).containsExactly("CREATE");
        assertThat(agenda.changeStatus(id, 0, status)).hasStatusOk();
    }

    @Test
    void anAppointmentGetsItsRoomLater() {
        agenda.booked(agenda.booking(TEN));
        String without = agenda.booked(
                with(with(agenda.booking(TEN), "practitionerRoleId", agenda.otherPractitioner), "locationId", null));

        assertConflict(agenda.assignRoom(without, 0, agenda.room), ROOM_BUSY);
        MvcTestResult assigned = agenda.assignRoom(without, 0, agenda.otherRoom);
        assertThat(AgendaFixture.<String>read(assigned, "$.locationId")).isEqualTo(agenda.otherRoom.toString());
        assertThat(AgendaFixture.<Object>read(agenda.assignRoom(without, 1, null), "$.locationId"))
                .isNull();
    }

    @Test
    void anAppointmentMayBeMarkedWithoutOverlappingAnything() {
        String ordinary = agenda.booked(agenda.booking(TEN));

        MvcTestResult marked = agenda.move(ordinary, 0, special(agenda.slot(TEN)));

        assertThat(AgendaFixture.<String>read(marked, "$.specialCase.reason")).isEqualTo("Motivo inventado Narval");
    }

    private static List<String> subtypes(UUID appointment) throws SQLException {
        return AuditLogDatabase.entries(CLINIC_A, appointment).stream()
                .map(StoredEntry::details)
                .filter(java.util.Objects::nonNull)
                .map(details -> details.replaceFirst("^\\{\"subtype\": \"([A-Z_]+)\"}$", "$1"))
                .toList();
    }
}
