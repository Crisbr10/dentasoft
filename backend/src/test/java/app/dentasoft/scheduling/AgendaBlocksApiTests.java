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
import app.dentasoft.identity.ClinicRole;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * Blocks of a practitioner, a room or the whole clinic (M06-T03, ADR 0040): they cancel no appointment, and answer with
 * the ones they overlap, identifiers and times only.
 */
@IntegrationTest
@AutoConfigureMockMvc
class AgendaBlocksApiTests {

    private static final String PATH = "/api/v1/clinic/agenda-blocks";

    /** The whole invented day of {@link AgendaFixture#TEN}, in UTC. */
    private static final Instant DAY = Instant.parse("2030-03-04T00:00:00Z");

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private WebApplicationContext context;

    private AgendaFixture agenda;

    @BeforeEach
    void seed() throws SQLException {
        agenda = new AgendaFixture(mvc, context);
        agenda.seed();
        agenda.linkPractitioner(agenda.practitioner, HYGIENIST);
    }

    @AfterEach
    void deleteData() throws SQLException {
        agenda.delete();
    }

    @Test
    void aBlockOverAppointmentsCancelsNoneAndListsThem() throws SQLException {
        String first = agenda.booked(agenda.booking(TEN));
        String second = agenda.booked(agenda.booking(TEN.plus(Duration.ofHours(2))));
        String cancelled = agenda.booked(agenda.booking(TEN.plus(Duration.ofHours(4))));
        agenda.through(cancelled, "CANCELLED");
        // Another practitioner's, and one of the next day.
        agenda.booked(
                with(with(agenda.booking(TEN), "practitionerRoleId", agenda.otherPractitioner), "locationId", null));
        agenda.booked(agenda.booking(TEN.plus(Duration.ofDays(1))));

        MvcTestResult created = create(ADMIN, block("PRACTITIONER", agenda.practitioner, null, "VACATION"));

        assertThat(created).as(text(created)).hasStatus(HttpStatus.CREATED);
        String id = read(created, "$.block.id");
        assertThat(created).headers().hasValue("Location", PATH + "/" + id);
        assertThat(created).bodyJson().isStrictlyEqualTo("""
                {"block": {"id": "%s", "scope": "PRACTITIONER", "practitionerRoleId": "%s", "locationId": null,
                           "reason": "VACATION", "startsAt": "2030-03-04T00:00:00Z", "endsAt": "2030-03-05T00:00:00Z",
                           "version": 0},
                 "affectedAppointments": [
                   {"id": "%s", "practitionerRoleId": "%s", "locationId": "%s",
                    "startsAt": "2030-03-04T10:00:00Z", "endsAt": "2030-03-04T10:30:00Z"},
                   {"id": "%s", "practitionerRoleId": "%s", "locationId": "%s",
                    "startsAt": "2030-03-04T12:00:00Z", "endsAt": "2030-03-04T12:30:00Z"}]}
                """.formatted(
                        id,
                        agenda.practitioner,
                        first,
                        agenda.practitioner,
                        agenda.room,
                        second,
                        agenda.practitioner,
                        agenda.room));
        assertThat(agenda.get("/" + first))
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("SCHEDULED");
        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(id)))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::actorId)
                .containsExactly(tuple("CREATE", "AVAILABILITY_BLOCK", ADMIN));
    }

    @Test
    void aRoomBlockCoversTheRoomAndAClinicBlockEverything() {
        String inRoom = agenda.booked(agenda.booking(TEN));
        String elsewhere = agenda.booked(with(
                with(agenda.booking(TEN), "practitionerRoleId", agenda.otherPractitioner),
                "locationId",
                agenda.otherRoom));

        MvcTestResult room = create(ADMIN, block("ROOM", null, agenda.room, "OTHER"));
        MvcTestResult clinic = create(ADMIN, block("CLINIC", null, null, "HOLIDAY"));

        assertThat(room).hasStatus(HttpStatus.CREATED);
        assertThat(room)
                .bodyJson()
                .extractingPath("$.affectedAppointments[*].id")
                .asArray()
                .containsExactly(inRoom);
        assertThat(clinic)
                .bodyJson()
                .extractingPath("$.affectedAppointments[*].id")
                .asArray()
                .containsExactlyInAnyOrder(inRoom, elsewhere);
    }

    /** A practitioner block names only its practitioner; a room block, only its room; a clinic block, neither. */
    @ParameterizedTest
    @CsvSource(
            value = {
                "PRACTITIONER,false,false",
                "PRACTITIONER,true,true",
                "ROOM,false,false",
                "ROOM,true,true",
                "CLINIC,true,false",
                "CLINIC,false,true"
            })
    void referencesThatDoNotMatchTheScopeAreRefused(String scope, boolean practitioner, boolean room) {
        MvcTestResult refused = create(
                ADMIN, block(scope, practitioner ? agenda.practitioner : null, room ? agenda.room : null, "OTHER"));

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(refused).bodyJson().extractingPath("$.title").isEqualTo("Bloqueo no válido");
    }

    @ParameterizedTest
    @CsvSource({
        "2030-03-04T10:00:00Z,2030-03-04T10:00:00Z",
        "2030-03-04T10:00:00Z,2030-03-04T09:00:00Z",
        "2030-03-04T00:00:00Z,2031-03-06T00:00:00Z"
    })
    void anInvalidIntervalIsRefused(String start, String end) {
        Map<String, Object> body = block("CLINIC", null, null, "HOLIDAY");
        body.put("startsAt", start);
        body.put("endsAt", end);

        MvcTestResult refused = create(ADMIN, body);

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(refused).bodyJson().extractingPath("$.title").isEqualTo("Periodo del bloqueo no válido");
    }

    @Test
    void anInactivePractitionerOrRoomGetsNoNewBlocks() {
        agenda.deactivatePractitioner(agenda.otherPractitioner);
        agenda.deactivateRoom(agenda.otherRoom);

        assertConflict(
                create(ADMIN, block("PRACTITIONER", agenda.otherPractitioner, null, "OTHER")),
                "practitioner-unavailable");
        assertConflict(create(ADMIN, block("ROOM", null, agenda.otherRoom, "OTHER")), "location-unavailable");
    }

    @Test
    void blocksAreListedByPeriodChangedAndRemoved() {
        String id = read(create(ADMIN, block("CLINIC", null, null, "HOLIDAY")), "$.block.id");

        assertThat(list(DAY.minus(Duration.ofDays(1)), DAY.plus(Duration.ofDays(2))))
                .bodyJson()
                .extractingPath("$[*].id")
                .asArray()
                .containsExactly(id);
        assertThat(list(DAY.plus(Duration.ofDays(1)), DAY.plus(Duration.ofDays(2))))
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .isEmpty();

        MvcTestResult changed = send(
                HttpMethod.PUT,
                "/" + id,
                ADMIN,
                Map.of(
                        "reason",
                        "TRAINING",
                        "startsAt",
                        "2030-03-04T09:00:00Z",
                        "endsAt",
                        "2030-03-04T11:00:00Z",
                        "version",
                        0));
        assertThat(changed).as(text(changed)).hasStatus(HttpStatus.OK);
        assertThat(changed).bodyJson().extractingPath("$.block.reason").isEqualTo("TRAINING");
        assertConflict(send(HttpMethod.POST, "/" + id + "/removal", ADMIN, Map.of("version", 0)), "version-conflict");

        assertThat(send(HttpMethod.POST, "/" + id + "/removal", ADMIN, Map.of("version", 1)))
                .hasStatus(HttpStatus.NO_CONTENT);
        assertThat(list(DAY, DAY.plus(Duration.ofDays(1))))
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .isEmpty();
    }

    @Test
    void aListCoversAtMostAYear() {
        MvcTestResult refused = list(DAY, DAY.plus(Duration.ofDays(367)));

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(refused).bodyJson().extractingPath("$.title").isEqualTo("Periodo no válido");
        assertThat(list(DAY, DAY.plus(Duration.ofDays(366)))).hasStatus(HttpStatus.OK);
    }

    @ParameterizedTest
    @EnumSource(names = {"ODONTOLOGO", "HIGIENISTA"})
    void aPractitionerBlocksOnlyTheirOwnTime(ClinicRole role) {
        UUID user = role == ClinicRole.ODONTOLOGO ? DENTIST : HYGIENIST;
        UUID ownRecord = role == ClinicRole.ODONTOLOGO ? agenda.otherPractitioner : agenda.practitioner;
        UUID othersRecord = role == ClinicRole.ODONTOLOGO ? agenda.practitioner : agenda.otherPractitioner;
        agenda.linkPractitioner(agenda.otherPractitioner, DENTIST);

        MvcTestResult own = create(user, block("PRACTITIONER", ownRecord, null, "TRAINING"));
        assertThat(own).as(text(own)).hasStatus(HttpStatus.CREATED);
        String ownPath = "/" + read(own, "$.block.id");
        assertForbidden(create(user, block("PRACTITIONER", othersRecord, null, "VACATION")));
        assertForbidden(create(user, block("ROOM", null, agenda.room, "OTHER")));
        assertForbidden(create(user, block("CLINIC", null, null, "HOLIDAY")));

        for (Map<String, Object> notTheirs : List.of(
                block("PRACTITIONER", othersRecord, null, "VACATION"),
                block("ROOM", null, agenda.room, "OTHER"),
                block("CLINIC", null, null, "HOLIDAY"))) {
            String path = "/" + read(create(ADMIN, notTheirs), "$.block.id");
            assertForbidden(send(HttpMethod.PUT, path, user, change("OTHER")));
            assertForbidden(send(HttpMethod.POST, path + "/removal", user, Map.of("version", 0)));
        }

        // They see every block, not only their own.
        assertThat(agenda.sendTo(HttpMethod.GET, listUri(DAY, DAY.plus(Duration.ofDays(1))), user, CLINIC_A, null))
                .hasStatus(HttpStatus.OK)
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .hasSize(4);
        MvcTestResult changed = send(HttpMethod.PUT, ownPath, user, change("OTHER"));
        assertThat(changed).as(text(changed)).hasStatus(HttpStatus.OK);
        assertThat(send(HttpMethod.POST, ownPath + "/removal", user, Map.of("version", 1)))
                .hasStatus(HttpStatus.NO_CONTENT);
    }

    @Test
    void aDentistWithoutAPractitionerRecordManagesNoBlock() {
        String path = "/" + read(create(ADMIN, blockOf("PRACTITIONER")), "$.block.id");

        assertForbidden(create(DENTIST, blockOf("PRACTITIONER")));
        assertForbidden(send(HttpMethod.PUT, path, DENTIST, change("OTHER")));
        assertForbidden(send(HttpMethod.POST, path + "/removal", DENTIST, Map.of("version", 0)));
    }

    /** The administrator and reception manage every block; reception has no practitioner record (M06-T07). */
    @ParameterizedTest
    @CsvSource({
        "ADMIN_CLINICA, PRACTITIONER", "ADMIN_CLINICA, ROOM", "ADMIN_CLINICA, CLINIC",
        "RECEPCION, PRACTITIONER", "RECEPCION, ROOM", "RECEPCION, CLINIC"
    })
    void theAdministratorAndReceptionManageEveryBlock(ClinicRole role, String scope) {
        UUID user = role == ClinicRole.RECEPCION ? RECEPTIONIST : ADMIN;

        MvcTestResult created = create(user, blockOf(scope));
        assertThat(created).as(text(created)).hasStatus(HttpStatus.CREATED);
        String path = "/" + read(created, "$.block.id");

        MvcTestResult changed = send(HttpMethod.PUT, path, user, change("OTHER"));
        assertThat(changed).as(text(changed)).hasStatus(HttpStatus.OK);
        assertThat(changed).bodyJson().extractingPath("$.block.reason").isEqualTo("OTHER");
        assertThat(send(HttpMethod.POST, path + "/removal", user, Map.of("version", 1)))
                .hasStatus(HttpStatus.NO_CONTENT);
        assertThat(list(DAY, DAY.plus(Duration.ofDays(1))))
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PRACTITIONER", "ROOM", "CLINIC"})
    void billingManagesNoBlock(String scope) {
        String path = "/" + read(create(ADMIN, blockOf(scope)), "$.block.id");

        assertForbidden(create(BILLING, blockOf(scope)));
        assertForbidden(send(HttpMethod.PUT, path, BILLING, change("OTHER")));
        assertForbidden(send(HttpMethod.POST, path + "/removal", BILLING, Map.of("version", 0)));
    }

    @Test
    void receptionDoesNotManageTheBlocksOfAnotherClinic() {
        String path = PATH + "/" + read(create(ADMIN, blockOf("CLINIC")), "$.block.id");

        assertThat(agenda.sendTo(HttpMethod.PUT, path, RECEPTIONIST_B, CLINIC_B, change("OTHER")))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(agenda.sendTo(HttpMethod.POST, path + "/removal", RECEPTIONIST_B, CLINIC_B, Map.of("version", 0)))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertForbidden(agenda.sendTo(HttpMethod.POST, PATH, RECEPTIONIST_B, CLINIC_A, blockOf("CLINIC")));
        assertThat(list(DAY, DAY.plus(Duration.ofDays(1))))
                .bodyJson()
                .extractingPath("$[*].reason")
                .asArray()
                .containsExactly("HOLIDAY");
    }

    @Test
    void billingDoesNotSeeTheBlocksNorDoesAnotherClinic() {
        create(ADMIN, block("CLINIC", null, null, "HOLIDAY"));

        assertForbidden(
                agenda.sendTo(HttpMethod.GET, listUri(DAY, DAY.plus(Duration.ofDays(1))), BILLING, CLINIC_A, null));
        assertThat(agenda.sendTo(
                        HttpMethod.GET, listUri(DAY, DAY.plus(Duration.ofDays(1))), RECEPTIONIST_B, CLINIC_B, null))
                .hasStatus(HttpStatus.OK)
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .isEmpty();
    }

    private MvcTestResult create(UUID user, Map<String, Object> body) {
        return send(HttpMethod.POST, "", user, body);
    }

    private MvcTestResult list(Instant from, Instant to) {
        return agenda.sendTo(HttpMethod.GET, listUri(from, to), RECEPTIONIST, CLINIC_A, null);
    }

    private static String listUri(Instant from, Instant to) {
        return PATH + "?from=" + from + "&to=" + to;
    }

    private MvcTestResult send(HttpMethod method, String path, UUID user, @Nullable Object body) {
        return agenda.sendTo(method, PATH + path, user, CLINIC_A, body);
    }

    /** A block of each scope, with the reference it needs. */
    private Map<String, Object> blockOf(String scope) {
        return switch (scope) {
            case "PRACTITIONER" -> block(scope, agenda.practitioner, null, "HOLIDAY");
            case "ROOM" -> block(scope, null, agenda.room, "HOLIDAY");
            default -> block(scope, null, null, "HOLIDAY");
        };
    }

    /** Another reason for the same day, on the block's first version. */
    private static Map<String, Object> change(String reason) {
        return Map.of("reason", reason, "startsAt", DAY, "endsAt", DAY.plus(Duration.ofDays(1)), "version", 0);
    }

    /** A block of the whole invented day. */
    private static Map<String, Object> block(
            String scope, @Nullable UUID practitioner, @Nullable UUID room, String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("scope", scope);
        body.put("practitionerRoleId", practitioner);
        body.put("locationId", room);
        body.put("reason", reason);
        body.put("startsAt", DAY);
        body.put("endsAt", DAY.plus(Duration.ofDays(1)));
        return body;
    }
}
