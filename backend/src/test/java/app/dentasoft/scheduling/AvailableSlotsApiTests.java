package app.dentasoft.scheduling;

import static app.dentasoft.scheduling.AgendaFixture.BILLING;
import static app.dentasoft.scheduling.AgendaFixture.CLINIC_A;
import static app.dentasoft.scheduling.AgendaFixture.DENTIST;
import static app.dentasoft.scheduling.AgendaFixture.RECEPTIONIST;
import static app.dentasoft.scheduling.AgendaFixture.TEN;
import static app.dentasoft.scheduling.AgendaFixture.read;
import static app.dentasoft.scheduling.AgendaFixture.special;
import static app.dentasoft.scheduling.AgendaFixture.text;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * The search of free slots (M06-T03, ADR 0040): only slots really free, on the grid, inside the schedule and the
 * opening hours, never in the past, by pages with the total.
 */
@IntegrationTest
@AutoConfigureMockMvc
class AvailableSlotsApiTests {

    private static final String PATH = "/api/v1/clinic/available-slots";

    /** The Monday of {@link AgendaFixture#TEN}: in Madrid, 11:00 (+01:00). */
    private static final LocalDate MONDAY = LocalDate.of(2030, 3, 4);

    /** From 09:00 to 13:00, 30 minutes every 15: 09:00 to 12:30, fifteen slots. */
    private static final int A_MORNING = 15;

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private WebApplicationContext context;

    private AgendaFixture agenda;

    @BeforeEach
    void seed() throws SQLException {
        agenda = new AgendaFixture(mvc, context);
        agenda.seed();
        agenda.open(LocalTime.of(9, 0), LocalTime.of(14, 0), DayOfWeek.MONDAY);
        agenda.schedule(agenda.practitioner, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(13, 0), MONDAY);
    }

    @AfterEach
    void deleteData() throws SQLException {
        agenda.delete();
    }

    @Test
    void aPageOfSlotsOnTheGridWithTheTotal() {
        MvcTestResult result = search(Map.of("size", "4"));

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(starts(result)).containsExactly("09:00", "09:15", "09:30", "09:45");
        Map<String, Object> first = read(result, "$.content[0]");
        assertThat(first)
                .containsExactlyInAnyOrderEntriesOf(with(
                        new LinkedHashMap<>(Map.of(
                                "startsAt", "2030-03-04T09:00:00+01:00",
                                "endsAt", "2030-03-04T09:30:00+01:00",
                                "practitionerRoleId", agenda.practitioner.toString())),
                        "locationId",
                        null));
        assertThat((Integer) read(result, "$.page.totalElements")).isEqualTo(A_MORNING);
        assertThat(starts(search(Map.of("size", "4", "page", "3")))).containsExactly("12:00", "12:15", "12:30");
    }

    @Test
    void theStepOfTheClinicSetsTheGrid() {
        agenda.slotStep(30);

        assertThat(starts(search(Map.of())))
                .containsExactly("09:00", "09:30", "10:00", "10:30", "11:00", "11:30", "12:00", "12:30");
    }

    @Test
    void appointmentsTakeTheirSlotButCancelledOnesDoNot() {
        agenda.booked(agenda.booking(TEN));
        String cancelled = agenda.booked(agenda.booking(TEN.plus(Duration.ofHours(1))));
        agenda.through(cancelled, "CANCELLED");

        // 11:00 to 11:30 taken: no slot starts at 10:45, 11:00 nor 11:15.
        assertThat(starts(search(Map.of()))).hasSize(A_MORNING - 3).doesNotContain("10:45", "11:00", "11:15");
    }

    @Test
    void aSpecialCaseTakesItsSlotToo() {
        agenda.booked(agenda.booking(TEN));
        // Without a room: a special case overlaps the practitioner, never the room.
        agenda.booked(special(with(agenda.booking(TEN.plus(Duration.ofMinutes(15))), "locationId", null)));

        assertThat(starts(search(Map.of()))).hasSize(A_MORNING - 4).doesNotContain("10:45", "11:00", "11:15", "11:30");
    }

    @Test
    void aBlockOfThePractitionerOrOfTheClinicTakesItsTime() {
        UUID other = agenda.otherPractitioner;
        agenda.schedule(other, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(13, 0), MONDAY);
        assertThat(create(block("PRACTITIONER", agenda.practitioner, null, "10:00", "13:00")))
                .hasStatus(HttpStatus.CREATED);

        List<String> both = practitioners(search(Map.of("size", "100")));
        assertThat(both).filteredOn(other.toString()::equals).hasSize(A_MORNING);
        assertThat(both).filteredOn(agenda.practitioner.toString()::equals).hasSize(3);
        assertThat(starts(search(Map.of("practitionerRoleId", agenda.practitioner.toString()))))
                .containsExactly("09:00", "09:15", "09:30");

        assertThat(create(block("CLINIC", null, null, "09:00", "13:00"))).hasStatus(HttpStatus.CREATED);
        assertThat((Integer) read(search(Map.of()), "$.page.totalElements")).isZero();
    }

    @Test
    void anAskedRoomMustBeFreeToo() {
        UUID other = agenda.otherPractitioner;
        agenda.schedule(other, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(13, 0), MONDAY);
        agenda.booked(agenda.booking(TEN));
        assertThat(create(block("ROOM", null, agenda.room, "12:00", "13:00"))).hasStatus(HttpStatus.CREATED);
        assertThat(create(block("ROOM", null, agenda.otherRoom, "09:00", "13:00")))
                .hasStatus(HttpStatus.CREATED);

        MvcTestResult inTheRoom =
                search(Map.of("practitionerRoleId", other.toString(), "locationId", agenda.room.toString()));

        // Taken by the other practitioner's appointment from 11:00 and by the room's block from 12:00.
        assertThat(starts(inTheRoom))
                .containsExactly("09:00", "09:15", "09:30", "09:45", "10:00", "10:15", "10:30", "11:30");
        List<String> rooms = read(inTheRoom, "$.content[*].locationId");
        assertThat(rooms).containsOnly(agenda.room.toString());
        assertThat(starts(search(Map.of("practitionerRoleId", other.toString()))))
                .hasSize(A_MORNING);
    }

    @Test
    void withoutAPractitionerOnlyTheActiveOnes() {
        UUID other = agenda.otherPractitioner;
        agenda.schedule(other, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(13, 0), MONDAY);
        agenda.deactivatePractitioner(other);

        assertThat(practitioners(search(Map.of("size", "100"))))
                .containsOnly(agenda.practitioner.toString())
                .hasSize(A_MORNING);
        assertThat((Integer) read(search(Map.of("practitionerRoleId", other.toString())), "$.page.totalElements"))
                .isZero();
    }

    @Test
    void theOpeningHoursLimitTheSchedule() {
        agenda.schedule(agenda.practitioner, DayOfWeek.MONDAY, LocalTime.of(13, 0), LocalTime.of(16, 0), MONDAY);

        // The clinic closes at 14:00: the last slot starts at 13:30.
        assertThat(starts(search(Map.of("fromTime", "13:00")))).containsExactly("13:00", "13:15", "13:30");
    }

    @Test
    void theWholeSlotLiesInTheBandOrTheHours() {
        agenda.schedule(agenda.practitioner, DayOfWeek.MONDAY, LocalTime.of(13, 0), LocalTime.of(14, 0), MONDAY);

        assertThat(starts(search(Map.of("band", "MORNING"))))
                .hasSize(A_MORNING + 4)
                .last()
                .isEqualTo("13:30");
        assertThat(starts(search(Map.of("band", "AFTERNOON")))).isEmpty();
        assertThat(starts(search(Map.of("fromTime", "12:00", "toTime", "13:00"))))
                .containsExactly("12:00", "12:15", "12:30");
    }

    @Test
    void neverInThePast() {
        ZoneId madrid = ZoneId.of("Europe/Madrid");
        LocalDate today = LocalDate.now(madrid);
        agenda.open(LocalTime.MIDNIGHT, LocalTime.of(23, 45), today.getDayOfWeek());
        agenda.schedule(agenda.practitioner, today.getDayOfWeek(), LocalTime.MIDNIGHT, LocalTime.of(23, 45), today);
        Instant before = Instant.now();

        MvcTestResult result = search(Map.of("from", today.toString(), "to", today.toString(), "size", "100"));

        assertThat(result).hasStatus(HttpStatus.OK);
        List<String> starts = read(result, "$.content[*].startsAt");
        assertThat(starts)
                .allSatisfy(start ->
                        assertThat(OffsetDateTime.parse(start).toInstant()).isAfterOrEqualTo(before.minusSeconds(1)));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
            delimiter = '|',
            value = {
                "to=2030-04-04|Periodo no válido",
                "to=2030-03-03|Periodo no válido",
                "durationMinutes=4|Duración no válida",
                "durationMinutes=721|Duración no válida",
                "size=101|Página no válida",
                "size=0|Página no válida",
                "page=-1|Página no válida",
                "band=MORNING&fromTime=09:00|Franja horaria no válida",
                "fromTime=12:00&toTime=12:00|Franja horaria no válida"
            })
    void anInvalidSearchIsA400(String query, String title) {
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            params.put(pair.substring(0, pair.indexOf('=')), pair.substring(pair.indexOf('=') + 1));
        }

        MvcTestResult result = search(params);

        assertThat(result).as(text(result)).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat((String) read(result, "$.title")).isEqualTo(title);
    }

    @Test
    void thirtyOneDaysIsTheLongestPeriod() {
        assertThat(search(Map.of("to", "2030-04-03"))).hasStatus(HttpStatus.OK);
    }

    @Test
    void whoeverWorksWithTheAgendaSearches() {
        assertThat(searchAs(DENTIST)).hasStatus(HttpStatus.OK);
        assertThat(searchAs(RECEPTIONIST)).hasStatus(HttpStatus.OK);
        assertThat(searchAs(BILLING)).hasStatus(HttpStatus.FORBIDDEN);
    }

    private MvcTestResult searchAs(UUID user) {
        return agenda.sendTo(HttpMethod.GET, uri(Map.of()), user, CLINIC_A, null);
    }

    private MvcTestResult search(Map<String, String> params) {
        return agenda.sendTo(HttpMethod.GET, uri(params), RECEPTIONIST, CLINIC_A, null);
    }

    private static String uri(Map<String, String> params) {
        Map<String, String> all = new LinkedHashMap<>();
        all.put("from", MONDAY.toString());
        all.put("to", MONDAY.toString());
        all.put("durationMinutes", "30");
        all.put("size", "50");
        all.putAll(params);
        StringBuilder uri = new StringBuilder(PATH).append('?');
        all.forEach((name, value) -> uri.append(name).append('=').append(value).append('&'));
        return uri.substring(0, uri.length() - 1);
    }

    private MvcTestResult create(Map<String, Object> block) {
        return agenda.sendTo(HttpMethod.POST, "/api/v1/clinic/agenda-blocks", AgendaFixture.ADMIN, CLINIC_A, block);
    }

    /** A block on {@link #MONDAY}, from and to wall-clock times of Madrid (+01:00 that day). */
    private static Map<String, Object> block(String scope, UUID practitioner, UUID room, String from, String to) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("scope", scope);
        body.put("practitionerRoleId", practitioner);
        body.put("locationId", room);
        body.put("reason", "TRAINING");
        body.put("startsAt", MONDAY + "T" + from + ":00+01:00");
        body.put("endsAt", MONDAY + "T" + to + ":00+01:00");
        return with(body, "reason", "TRAINING");
    }

    /** The wall-clock start of each slot of the page. */
    private static List<String> starts(MvcTestResult result) {
        assertThat(result).as(text(result)).hasStatus(HttpStatus.OK);
        List<String> starts = read(result, "$.content[*].startsAt");
        return starts.stream().map(start -> start.substring(11, 16)).toList();
    }

    private static List<String> practitioners(MvcTestResult result) {
        return read(result, "$.content[*].practitionerRoleId");
    }
}
