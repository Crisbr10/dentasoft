package app.dentasoft.scheduling;

import static app.dentasoft.scheduling.AgendaFixture.ADMIN;
import static app.dentasoft.scheduling.AgendaFixture.CLINIC_A;
import static app.dentasoft.scheduling.AgendaFixture.CLINIC_B;
import static app.dentasoft.scheduling.AgendaFixture.RECEPTIONIST;
import static app.dentasoft.scheduling.AgendaFixture.RECEPTIONIST_B;
import static app.dentasoft.scheduling.AgendaFixture.TEN;
import static app.dentasoft.scheduling.AgendaFixture.assertConflict;
import static app.dentasoft.scheduling.AgendaFixture.read;
import static app.dentasoft.scheduling.AgendaFixture.special;
import static app.dentasoft.scheduling.AgendaFixture.text;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.shared.ApiSecurity;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * Repeating the request of a new appointment whose answer was lost (#266, ADR 0042): the same {@code Idempotency-Key}
 * answers with the appointment it gave, and never gives another. Two at once are in {@link
 * AppointmentConcurrencyTests}.
 */
@IntegrationTest
@AutoConfigureMockMvc
class AppointmentRepeatsApiTests {

    private static final UUID KEY = UUID.fromString("7d1f6a52-0000-4000-8000-000000000266");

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

    /** Without the key, the repeated one was refused because of the first: «Franja ocupada». */
    @Test
    void repeatingAnAppointmentAnswersWithTheOneItGave() {
        MvcTestResult first = agenda.bookWithKey(KEY, withTexts(agenda.booking(TEN)));
        MvcTestResult repeated = agenda.bookWithKey(KEY, withTexts(agenda.booking(TEN)));

        assertCreated(first);
        assertRepeats(repeated, first);
        assertThat(repeated).bodyJson().isStrictlyEqualTo(text(first));
        assertThat(appointments()).isOne();
        assertThat(AgendaFixture.<List<?>>read(agenda.get("/" + read(first, "$.id") + "/status-history"), "$"))
                .hasSize(1);
    }

    /** Special cases may overlap and it has no room, so nothing else stopped the second one. */
    @Test
    void repeatingASpecialCaseWithoutARoomDoesNotGiveItTwice() {
        MvcTestResult first = agenda.bookWithKey(KEY, special(with(agenda.booking(TEN), "locationId", null)));
        MvcTestResult repeated = agenda.bookWithKey(KEY, special(with(agenda.booking(TEN), "locationId", null)));

        assertCreated(first);
        assertRepeats(repeated, first);
        assertThat(repeated).bodyJson().isStrictlyEqualTo(text(first));
        assertThat(appointments()).isOne();
    }

    /** The content is compared as it is stored: without the spaces around, and to the microsecond. */
    @Test
    void theSameContentWrittenInAnotherWayIsARepetition() {
        Map<String, Object> body = withTexts(agenda.booking(TEN));
        MvcTestResult first = agenda.bookWithKey(KEY, body);
        body.put("reason", "  " + body.get("reason") + "\n");
        body.put("startsAt", "2030-03-04T11:00:00.0000001+01:00");

        assertRepeats(agenda.bookWithKey(KEY, body), first);
    }

    /** The answer is the appointment as it is now: its first version would only end in a conflict. */
    @Test
    void repeatingAfterSomeoneMovedItAnswersWithItAsItIsNow() {
        MvcTestResult first = agenda.bookWithKey(KEY, agenda.booking(TEN));
        String id = read(first, "$.id");
        Instant later = TEN.plusSeconds(7200);
        assertThat(agenda.move(id, 0, agenda.slot(later))).hasStatusOk();

        MvcTestResult repeated = agenda.bookWithKey(KEY, agenda.booking(TEN));

        assertRepeats(repeated, first);
        assertThat(AgendaFixture.<String>read(repeated, "$.startsAt")).isEqualTo(later.toString());
        assertThat(AgendaFixture.<Integer>read(repeated, "$.version")).isOne();
        assertThat(appointments()).isOne();
    }

    /** What the first request checked is not checked again. */
    @Test
    void repeatingAfterThePractitionerAndTheRoomWereDeactivatedStillAnswers() {
        MvcTestResult first = agenda.bookWithKey(KEY, agenda.booking(TEN));
        agenda.deactivatePractitioner(agenda.practitioner);
        agenda.deactivateRoom(agenda.room);

        assertRepeats(agenda.bookWithKey(KEY, agenda.booking(TEN)), first);
    }

    static Stream<Arguments> otherContents() {
        return Stream.of(
                Arguments.of("startsAt", "2030-03-04T09:45:00Z"),
                Arguments.of("endsAt", "2030-03-04T10:45:00Z"),
                Arguments.of("locationId", null),
                Arguments.of("visitType", "EMERGENCY"),
                Arguments.of("reason", "Otro motivo inventado"),
                Arguments.of("reason", null),
                Arguments.of("notes", "Otras notas inventadas"),
                Arguments.of("specialCase", Map.of("reason", "Motivo inventado Narval")));
    }

    @ParameterizedTest
    @MethodSource("otherContents")
    void theSameKeyWithOtherContentIsRefused(String field, @Nullable Object value) {
        assertCreated(agenda.bookWithKey(KEY, withTexts(agenda.booking(TEN))));

        assertKeyReused(agenda.bookWithKey(KEY, with(withTexts(agenda.booking(TEN)), field, value)));
        assertThat(appointments()).isOne();
    }

    @Test
    void theSameKeyForAnotherPatientOrPractitionerIsRefused() {
        assertCreated(agenda.bookWithKey(KEY, agenda.booking(TEN)));

        assertKeyReused(agenda.bookWithKey(KEY, with(agenda.booking(TEN), "patientId", agenda.addPatient(2))));
        assertKeyReused(
                agenda.bookWithKey(KEY, with(agenda.booking(TEN), "practitionerRoleId", agenda.otherPractitioner)));
        assertThat(appointments()).isOne();
    }

    /** One text moved to the next field is other content. */
    @Test
    void theFieldsOfTheContentAreNeverMixedUp() {
        assertCreated(agenda.bookWithKey(KEY, with(agenda.booking(TEN), "reason", "Texto")));

        assertKeyReused(agenda.bookWithKey(KEY, with(agenda.booking(TEN), "notes", "Texto")));
    }

    /** A refused request gave nothing, so its key still may: with the same content or with other. */
    @Test
    void aRefusedRequestDoesNotUseItsKey() {
        String inTheWay = agenda.booked(agenda.booking(TEN));
        assertConflict(agenda.bookWithKey(KEY, agenda.booking(TEN)), "appointment-room-busy");
        agenda.through(inTheWay, "CANCELLED");

        assertCreated(agenda.bookWithKey(KEY, agenda.booking(TEN)));
    }

    @ParameterizedTest
    @CsvSource(
            value = {
                "''",
                "narval",
                "7d1f6a52-0000-4000-8000-00000000026",
                "1-1-1-1-1",
                "{7d1f6a52-0000-4000-8000-000000000266}"
            })
    void anInvalidKeyIsABadRequestThatDoesNotRepeatIt(String key) {
        MvcTestResult refused = agenda.bookWithKeys(RECEPTIONIST, CLINIC_A, agenda.booking(TEN), key);

        assertKeyMissing(refused);
        if (!key.isEmpty()) {
            assertThat(text(refused)).doesNotContain(key);
        }
        assertThat(appointments()).isZero();
    }

    @Test
    void exactlyOneKeyIsNeeded() {
        assertKeyMissing(agenda.bookWithKeys(RECEPTIONIST, CLINIC_A, agenda.booking(TEN)));
        assertKeyMissing(
                agenda.bookWithKeys(RECEPTIONIST, CLINIC_A, agenda.booking(TEN), KEY.toString(), KEY.toString()));
        assertThat(appointments()).isZero();
    }

    /** The same key in two clinics is two appointments, and neither clinic learns of the other's. */
    @Test
    void aKeyIsOnlyOfItsClinic() {
        Map<String, Object> bodyB = with(agenda.booking(TEN), "patientId", agenda.patientB);
        bodyB.put("practitionerRoleId", agenda.practitionerB);
        bodyB.put("locationId", null);

        MvcTestResult inA = agenda.bookWithKey(KEY, agenda.booking(TEN));
        MvcTestResult inB = agenda.bookWithKeys(RECEPTIONIST_B, CLINIC_B, bodyB, KEY.toString());

        assertCreated(inA);
        assertCreated(inB);
        assertThat(AgendaFixture.<String>read(inB, "$.id")).isNotEqualTo(read(inA, "$.id"));
        assertRepeats(agenda.bookWithKeys(RECEPTIONIST_B, CLINIC_B, bodyB, KEY.toString()), inB);
        assertRepeats(agenda.bookWithKey(KEY, agenda.booking(TEN)), inA);
    }

    /** It may show what others wrote in it since, so it is a read of the appointment, by who repeats. */
    @Test
    void aRepetitionIsAuditedAsARead() throws SQLException {
        String id = read(agenda.bookWithKey(KEY, agenda.booking(TEN)), "$.id");
        assertThat(reads(id)).isEmpty();

        assertThat(agenda.bookWithKeys(ADMIN, CLINIC_A, agenda.booking(TEN), KEY.toString()))
                .hasStatus(HttpStatus.CREATED);

        assertThat(reads(id)).containsExactly(ADMIN);
    }

    private static List<UUID> reads(String appointment) throws SQLException {
        return AuditLogDatabase.entries(CLINIC_A, UUID.fromString(appointment)).stream()
                .filter(entry -> "READ".equals(entry.action()))
                .map(AuditLogDatabase.StoredEntry::actorId)
                .toList();
    }

    private static Map<String, Object> withTexts(Map<String, Object> body) {
        return with(with(body, "reason", "Motivo inventado Okapi"), "notes", "Notas inventadas");
    }

    private int appointments() {
        return AgendaFixture.<Integer>read(agenda.get(""), "$.page.totalElements");
    }

    private static void assertCreated(MvcTestResult result) {
        assertThat(result).as(text(result)).hasStatus(HttpStatus.CREATED);
        assertThat(result).doesNotContainHeader(ApiSecurity.IDEMPOTENT_REPLAYED_HEADER);
    }

    private static void assertRepeats(MvcTestResult repeated, MvcTestResult first) {
        assertThat(repeated).as(text(repeated)).hasStatus(HttpStatus.CREATED);
        assertThat(repeated).hasHeader(ApiSecurity.IDEMPOTENT_REPLAYED_HEADER, "true");
        String id = read(first, "$.id");
        assertThat(AgendaFixture.<String>read(repeated, "$.id")).isEqualTo(id);
        assertThat(repeated).hasHeader("Location", AgendaFixture.PATH + "/" + id);
    }

    private static void assertKeyReused(MvcTestResult refused) {
        assertThat(refused).as(text(refused)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        Map<String, Object> problem = read(refused, "$");
        assertThat(problem)
                .containsEntry("type", "urn:dentasoft:problem:appointment-idempotency-key-reused")
                .containsEntry("title", "Petición repetida con otros datos");
        assertThat(problem.keySet()).isSubsetOf("type", "title", "status", "detail", "instance");
        assertThat(refused).doesNotContainHeader(ApiSecurity.IDEMPOTENT_REPLAYED_HEADER);
    }

    private static void assertKeyMissing(MvcTestResult refused) {
        assertThat(refused).as(text(refused)).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(AgendaFixture.<String>read(refused, "$.title")).isEqualTo("Clave de la petición no válida");
    }
}
