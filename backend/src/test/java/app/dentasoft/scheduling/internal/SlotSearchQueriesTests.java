package app.dentasoft.scheduling.internal;

import static app.dentasoft.scheduling.AgendaFixture.CLINIC_A;
import static app.dentasoft.scheduling.AgendaFixture.RECEPTIONIST;
import static app.dentasoft.scheduling.AgendaFixture.read;
import static app.dentasoft.scheduling.AgendaFixture.text;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestPostgresConfiguration;
import app.dentasoft.scheduling.AgendaFixture;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * What the search reads (M06-T03, ADR 0040): every appointment and block of the period in one query, including what
 * the entities hide, and the rest in memory, also for a whole month of several practitioners.
 */
@IntegrationTest
@AutoConfigureMockMvc
class SlotSearchQueriesTests {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final LocalDate MONDAY = LocalDate.of(2030, 3, 4);
    private static final List<DayOfWeek> WEEKDAYS =
            List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY);

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private WebApplicationContext context;

    @MockitoSpyBean
    private BusyIntervals busy;

    private AgendaFixture agenda;

    @BeforeEach
    void seed() throws SQLException {
        agenda = new AgendaFixture(mvc, context);
        agenda.seed();
        agenda.open(LocalTime.of(9, 0), LocalTime.of(14, 0), WEEKDAYS.toArray(DayOfWeek[]::new));
    }

    @AfterEach
    void deleteData() throws SQLException {
        agenda.delete();
    }

    /**
     * March 2030, 31 days with the spring change on the 31st: four practitioners from 09:00 to 14:00 every weekday,
     * three of them with an appointment a day. Nineteen half-hour slots a day each, minus three per appointment.
     */
    @Test
    void aMonthOfSeveralPractitionersInOneQuery() {
        List<UUID> practitioners = List.of(
                agenda.practitioner,
                agenda.otherPractitioner,
                agenda.addPractitioner("Dr. Tercero"),
                agenda.addPractitioner("Dra. Cuarta"));
        LocalDate first = LocalDate.of(2030, 3, 1);
        for (UUID practitioner : practitioners) {
            for (DayOfWeek day : WEEKDAYS) {
                agenda.schedule(practitioner, day, LocalTime.of(9, 0), LocalTime.of(14, 0), first);
            }
        }
        int weekdays = 0;
        for (LocalDate day = first; day.getMonthValue() == 3; day = day.plusDays(1)) {
            if (WEEKDAYS.contains(day.getDayOfWeek())) {
                weekdays++;
                for (int i = 0; i < 3; i++) {
                    Instant start = day.atTime(10 + i, 0).atZone(MADRID).toInstant();
                    agenda.booked(with(
                            with(agenda.booking(start), "practitionerRoleId", practitioners.get(i)),
                            "locationId",
                            null));
                }
            }
        }
        clearInvocations(busy);

        MvcTestResult result = search("2030-03-01", "2030-03-31", "size=100");

        assertThat(result).as(text(result)).hasStatus(HttpStatus.OK);
        assertThat((Integer) read(result, "$.page.totalElements")).isEqualTo(weekdays * (4 * 19 - 3 * 3));
        assertThat(weekdays).isEqualTo(21);
        verify(busy, times(1)).between(any(), any(), any(), any());
    }

    /** The entity hides the appointments of blocked patients, but they keep their slot in the database. */
    @Test
    void anAppointmentOfABlockedPatientStillTakesItsSlotAndAMissedOneDoesNot() throws SQLException {
        agenda.schedule(agenda.practitioner, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(13, 0), MONDAY);
        agenda.booked(agenda.booking(AgendaFixture.TEN));
        String missed = agenda.booked(agenda.booking(AgendaFixture.TEN.plusSeconds(3600)));
        block(agenda.patient);
        asOwner("UPDATE appointment SET status = 'NO_SHOW' WHERE id = ?", UUID.fromString(missed));

        MvcTestResult result = search("2030-03-04", "2030-03-04", "size=100");

        List<String> starts = read(result, "$.content[*].startsAt");
        assertThat(starts)
                .hasSize(15 - 3)
                .doesNotContain("2030-03-04T10:45:00+01:00", "2030-03-04T11:00:00+01:00", "2030-03-04T11:15:00+01:00")
                .contains("2030-03-04T12:00:00+01:00");
    }

    private MvcTestResult search(String from, String to, String extra) {
        return agenda.sendTo(
                HttpMethod.GET,
                "/api/v1/clinic/available-slots?from=" + from + "&to=" + to + "&durationMinutes=30&" + extra,
                RECEPTIONIST,
                CLINIC_A,
                null);
    }

    /**
     * Blocks the patient as the superuser with the triggers off in that session only: the real path needs an expired
     * retention period (M04-T08), and only the result matters here.
     */
    private static void block(UUID patient) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsSuperuser()) {
            try (PreparedStatement replica = connection.prepareStatement("SET session_replication_role = replica")) {
                replica.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE patient SET deleted_at = now(), blocked_at = now() WHERE id = ?")) {
                statement.setObject(1, patient);
                assertThat(statement.executeUpdate()).isOne();
            }
        }
    }

    private static void asOwner(String sql, UUID id) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner()) {
            // Row Level Security is forced on the owner too.
            try (PreparedStatement tenant =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
                tenant.setString(1, CLINIC_A.toString());
                tenant.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, id);
                assertThat(statement.executeUpdate()).isOne();
            }
        }
    }
}
