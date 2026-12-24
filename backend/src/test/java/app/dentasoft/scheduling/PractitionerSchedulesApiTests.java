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
import static app.dentasoft.scheduling.AgendaFixture.assertConflict;
import static app.dentasoft.scheduling.AgendaFixture.read;
import static app.dentasoft.scheduling.AgendaFixture.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import app.dentasoft.IntegrationTest;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import app.dentasoft.identity.ClinicRole;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * The practitioners' weekly schedules (M06-T03, ADR 0040): inside the opening hours, without overlaps, managed by the
 * administrator for everyone and by each practitioner for themselves, and audited.
 */
@IntegrationTest
@AutoConfigureMockMvc
class PractitionerSchedulesApiTests {

    private static final String PATH = "/api/v1/clinic/practitioner-schedules";

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private WebApplicationContext context;

    private AgendaFixture agenda;

    @BeforeEach
    void seed() throws SQLException {
        agenda = new AgendaFixture(mvc, context);
        agenda.seed();
        // Mornings on weekdays, and two slots on Mondays.
        agenda.open(LocalTime.of(9, 0), LocalTime.of(14, 0), DayOfWeek.MONDAY, DayOfWeek.TUESDAY);
        agenda.open(LocalTime.of(16, 0), LocalTime.of(20, 0), DayOfWeek.MONDAY);
        agenda.linkPractitioner(agenda.practitioner, HYGIENIST);
    }

    @AfterEach
    void deleteData() throws SQLException {
        agenda.delete();
    }

    @Test
    void theAdministratorAddsChangesListsAndRemovesASlot() throws SQLException {
        MvcTestResult created = create(ADMIN, slot(agenda.practitioner, "MONDAY", "09:00:40", "13:00", null));

        assertThat(created).as(text(created)).hasStatus(HttpStatus.CREATED);
        String id = read(created, "$.id");
        assertThat(created).headers().hasValue("Location", PATH + "/" + id);
        // Whole minutes, as the opening hours.
        assertThat(created).bodyJson().isStrictlyEqualTo("""
                {"id": "%s", "practitionerRoleId": "%s", "dayOfWeek": "MONDAY", "startTime": "09:00:00",
                 "endTime": "13:00:00", "validFrom": "2030-01-01", "validTo": null, "version": 0}
                """.formatted(id, agenda.practitioner));

        MvcTestResult changed = send(
                HttpMethod.PUT,
                "/" + id,
                ADMIN,
                Map.of(
                        "startTime",
                        "16:30",
                        "endTime",
                        "19:00",
                        "validFrom",
                        "2030-01-01",
                        "validTo",
                        "2030-06-30",
                        "version",
                        0));
        // Outside the morning slot on Monday, but inside the afternoon one.
        assertThat(changed).as(text(changed)).hasStatus(HttpStatus.OK);
        assertThat(changed).bodyJson().extractingPath("$.startTime").isEqualTo("16:30:00");
        assertThat(changed).bodyJson().extractingPath("$.validTo").isEqualTo("2030-06-30");

        MvcTestResult listed = send(HttpMethod.GET, "?practitionerRoleId=" + agenda.practitioner, RECEPTIONIST, null);
        assertThat(listed)
                .hasStatus(HttpStatus.OK)
                .bodyJson()
                .extractingPath("$[*].id")
                .asArray()
                .containsExactly(id);

        assertThat(send(HttpMethod.POST, "/" + id + "/removal", ADMIN, Map.of("version", 1)))
                .hasStatus(HttpStatus.NO_CONTENT);
        assertThat(send(HttpMethod.GET, "", RECEPTIONIST, null))
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .isEmpty();
        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(id)))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::actorId)
                .containsExactly(
                        tuple("CREATE", "PRACTITIONER_SCHEDULE", ADMIN),
                        tuple("UPDATE", "PRACTITIONER_SCHEDULE", ADMIN),
                        tuple("UPDATE", "PRACTITIONER_SCHEDULE", ADMIN));
    }

    @Test
    void listsEveryPractitionersSlotsByPractitionerDayAndTime() {
        create(ADMIN, slot(agenda.practitioner, "TUESDAY", "09:00", "10:00", null));
        create(ADMIN, slot(agenda.practitioner, "MONDAY", "16:00", "17:00", null));
        create(ADMIN, slot(agenda.practitioner, "MONDAY", "09:00", "10:00", null));

        MvcTestResult listed = send(HttpMethod.GET, "", RECEPTIONIST, null);

        assertThat(listed)
                .bodyJson()
                .extractingPath("$[*].startTime")
                .asArray()
                .containsExactly("09:00:00", "16:00:00", "09:00:00");
        assertThat(listed)
                .bodyJson()
                .extractingPath("$[*].dayOfWeek")
                .asArray()
                .containsExactly("MONDAY", "MONDAY", "TUESDAY");
    }

    /** Across two opening slots, on a closed day, or before the clinic opens. */
    @ParameterizedTest
    @CsvSource({"MONDAY,13:00,17:00", "WEDNESDAY,09:00,10:00", "TUESDAY,08:30,10:00", "TUESDAY,13:00,14:30"})
    void aSlotOutsideTheOpeningHoursIsRefused(String day, String start, String end) {
        MvcTestResult refused = create(ADMIN, slot(agenda.practitioner, day, start, end, null));

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(refused).bodyJson().extractingPath("$.title").isEqualTo("Fuera del horario de la clínica");
    }

    @ParameterizedTest
    @CsvSource(
            value = {"10:00,10:00,2030-01-01,", "11:00,10:00,2030-01-01,", "10:00,11:00,2030-01-01,2029-12-31"},
            nullValues = "")
    void anInvalidSlotIsRefused(String start, String end, String from, @Nullable String to) {
        Map<String, Object> body = slot(agenda.practitioner, "MONDAY", start, end, to);
        body.put("validFrom", from);

        MvcTestResult refused = create(ADMIN, body);

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(refused).bodyJson().extractingPath("$.title").isEqualTo("Franja de horario no válida");
    }

    @Test
    void missingFieldsAreNamed() {
        assertThat(create(ADMIN, Map.of()))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson()
                .extractingPath("$.errors[*].field")
                .asArray()
                .containsExactlyInAnyOrder("practitionerRoleId", "dayOfWeek", "startTime", "endTime", "validFrom");
    }

    @Test
    void anOverlappingSlotOfThePractitionerIsAConflict() {
        create(ADMIN, slot(agenda.practitioner, "MONDAY", "09:00", "12:00", null));

        assertConflict(create(ADMIN, slot(agenda.practitioner, "MONDAY", "11:00", "13:00", null)), "schedule-overlap");
        assertThat(create(ADMIN, slot(agenda.practitioner, "MONDAY", "12:00", "13:00", null)))
                .hasStatus(HttpStatus.CREATED);
        assertThat(create(ADMIN, slot(agenda.otherPractitioner, "MONDAY", "09:00", "12:00", null)))
                .hasStatus(HttpStatus.CREATED);
    }

    @Test
    void aChangeOnAnOldVersionIsAConflict() {
        String id = read(create(ADMIN, slot(agenda.practitioner, "MONDAY", "09:00", "12:00", null)), "$.id");

        assertConflict(
                send(
                        HttpMethod.PUT,
                        "/" + id,
                        ADMIN,
                        Map.of("startTime", "09:00", "endTime", "11:00", "validFrom", "2030-01-01", "version", 3)),
                "version-conflict");
        assertConflict(send(HttpMethod.POST, "/" + id + "/removal", ADMIN, Map.of("version", 3)), "version-conflict");
    }

    @Test
    void anInactivePractitionerGetsNoNewSlots() {
        agenda.deactivatePractitioner(agenda.otherPractitioner);

        assertConflict(
                create(ADMIN, slot(agenda.otherPractitioner, "MONDAY", "09:00", "12:00", null)),
                "practitioner-unavailable");
    }

    @ParameterizedTest
    @EnumSource(names = {"ODONTOLOGO", "HIGIENISTA"})
    void aPractitionerManagesTheirOwnSlotsOnly(ClinicRole role) {
        UUID user = role == ClinicRole.ODONTOLOGO ? DENTIST : HYGIENIST;
        UUID ownRecord = role == ClinicRole.ODONTOLOGO ? agenda.otherPractitioner : agenda.practitioner;
        UUID othersRecord = role == ClinicRole.ODONTOLOGO ? agenda.practitioner : agenda.otherPractitioner;
        agenda.linkPractitioner(agenda.otherPractitioner, DENTIST);

        MvcTestResult own = create(user, slot(ownRecord, "MONDAY", "09:00", "12:00", null));
        assertThat(own).as(text(own)).hasStatus(HttpStatus.CREATED);
        String id = read(own, "$.id");
        String othersId = read(create(ADMIN, slot(othersRecord, "MONDAY", "09:00", "12:00", null)), "$.id");

        assertForbidden(create(user, slot(othersRecord, "TUESDAY", "09:00", "12:00", null)));
        assertForbidden(send(HttpMethod.PUT, "/" + othersId, user, shorter()));
        assertForbidden(send(HttpMethod.POST, "/" + othersId + "/removal", user, Map.of("version", 0)));

        // They see everyone's schedule, not only their own.
        assertThat(send(HttpMethod.GET, "", user, null))
                .hasStatus(HttpStatus.OK)
                .bodyJson()
                .extractingPath("$[*].id")
                .asArray()
                .containsExactlyInAnyOrder(id, othersId);
        assertThat(send(HttpMethod.PUT, "/" + id, user, shorter())).hasStatus(HttpStatus.OK);
        assertThat(send(HttpMethod.POST, "/" + id + "/removal", user, Map.of("version", 1)))
                .hasStatus(HttpStatus.NO_CONTENT);
    }

    /** Reception manages the blocks (M06-T07), never the weekly schedule. */
    @Test
    void receptionSeesTheSchedulesButDoesNotChangeThem() {
        String id = read(create(ADMIN, slot(agenda.practitioner, "MONDAY", "09:00", "12:00", null)), "$.id");

        assertManagesNoSlot(RECEPTIONIST, id);
        assertThat(send(HttpMethod.GET, "", RECEPTIONIST, null))
                .hasStatus(HttpStatus.OK)
                .bodyJson()
                .extractingPath("$[*].id")
                .asArray()
                .containsExactly(id);
    }

    @Test
    void aDentistWithoutAPractitionerRecordManagesNoSlot() {
        String id = read(create(ADMIN, slot(agenda.practitioner, "MONDAY", "09:00", "12:00", null)), "$.id");

        assertManagesNoSlot(DENTIST, id);
    }

    @Test
    void billingDoesNotSeeTheSchedulesNorDoesAnotherClinic() {
        String id = read(create(ADMIN, slot(agenda.practitioner, "MONDAY", "09:00", "12:00", null)), "$.id");

        assertForbidden(send(HttpMethod.GET, "", BILLING, null));
        assertManagesNoSlot(BILLING, id);
        assertThat(agenda.sendTo(HttpMethod.GET, PATH, RECEPTIONIST_B, CLINIC_B, null))
                .hasStatus(HttpStatus.OK)
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .isEmpty();
    }

    private void assertManagesNoSlot(UUID user, String id) {
        assertForbidden(create(user, slot(agenda.practitioner, "TUESDAY", "09:00", "12:00", null)));
        assertForbidden(send(HttpMethod.PUT, "/" + id, user, shorter()));
        assertForbidden(send(HttpMethod.POST, "/" + id + "/removal", user, Map.of("version", 0)));
    }

    /** An earlier end, on the slot's first version. */
    private static Map<String, Object> shorter() {
        return Map.of("startTime", "09:00", "endTime", "11:00", "validFrom", "2030-01-01", "version", 0);
    }

    private MvcTestResult create(UUID user, Map<String, Object> body) {
        return send(HttpMethod.POST, "", user, body);
    }

    private MvcTestResult send(HttpMethod method, String path, UUID user, @Nullable Object body) {
        return agenda.sendTo(method, PATH + path, user, CLINIC_A, body);
    }

    private static Map<String, Object> slot(
            UUID practitioner, String day, String start, String end, @Nullable String validTo) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("practitionerRoleId", practitioner);
        body.put("dayOfWeek", day);
        body.put("startTime", start);
        body.put("endTime", end);
        body.put("validFrom", "2030-01-01");
        body.put("validTo", validTo);
        return body;
    }
}
