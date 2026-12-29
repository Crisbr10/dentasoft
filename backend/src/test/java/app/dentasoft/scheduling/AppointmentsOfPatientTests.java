package app.dentasoft.scheduling;

import static app.dentasoft.scheduling.AgendaFixture.ADMIN;
import static app.dentasoft.scheduling.AgendaFixture.CLINIC_A;
import static app.dentasoft.scheduling.AgendaFixture.CLINIC_B;
import static app.dentasoft.scheduling.AgendaFixture.TEN;
import static app.dentasoft.scheduling.AgendaFixture.special;
import static app.dentasoft.scheduling.AgendaFixture.startAt;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestTokens;
import app.dentasoft.patients.PatientDataExportSection;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.ClinicTransactions;
import com.jayway.jsonpath.JsonPath;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** What a patient's appointments add to their data export (ADR 0030) and to their retention period (ADR 0029). */
@IntegrationTest
@AutoConfigureMockMvc
class AppointmentsOfPatientTests {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private List<PatientDataExportSection> exportSections;

    @Autowired
    private ClinicTransactions transactions;

    @Autowired
    private JsonMapper json;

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

    /** All of them, in order: the cancelled and the missed ones too, each with every status it had. */
    @Test
    void theExportHasEveryAppointmentInOrderWithItsStatusesDecrypted() throws SQLException {
        String last = agenda.booked(with(agenda.booking(TEN.plus(Duration.ofDays(2))), "locationId", null));
        String cancelled = agenda.booked(
                with(with(special(agenda.booking(TEN)), "reason", "Motivo de prueba"), "notes", "Nota de prueba"));
        agenda.through(cancelled, "CANCELLED");
        String missed = agenda.booked(agenda.booking(TEN.plus(Duration.ofDays(1))));
        startAt(missed, Instant.now().minus(Duration.ofHours(1)));
        agenda.through(missed, "NO_SHOW");
        startAt(missed, TEN.plus(Duration.ofDays(1)));

        List<?> exported = exported(agenda);
        String document = json.writeValueAsString(exported);

        assertThat(JsonPath.<List<String>>read(document, "$[*].id")).containsExactly(cancelled, missed, last);
        assertThat(JsonPath.<List<String>>read(document, "$[0].statusHistory[*].toStatus"))
                .containsExactly("SCHEDULED", "CANCELLED");
        assertThat(JsonPath.<List<String>>read(document, "$[1].statusHistory[*].toStatus"))
                .containsExactly("SCHEDULED", "NO_SHOW");
        assertThat(JsonPath.<List<String>>read(document, "$[2].statusHistory[*].toStatus"))
                .containsExactly("SCHEDULED");
        assertThat(JsonPath.<String>read(document, "$[0].reason")).isEqualTo("Motivo de prueba");
        assertThat(JsonPath.<String>read(document, "$[0].notes")).isEqualTo("Nota de prueba");
        assertThat(JsonPath.<String>read(document, "$[0].specialCase.reason")).isEqualTo("Motivo inventado Narval");
        assertThat(exported.toString()).doesNotContain("Motivo", "Nota");
    }

    /** Where each cancellation came from; the ones stored before V034 say nothing, and are exported all the same. */
    @Test
    void theExportSaysWhereACancellationCameFrom() throws SQLException {
        String cancelled = agenda.booked(agenda.booking(TEN));
        agenda.through(cancelled, "CANCELLED");
        String old = agenda.booked(agenda.booking(TEN.plus(Duration.ofDays(1))));
        OldCancellations.insert(CLINIC_A, UUID.fromString(old));

        String document = json.writeValueAsString(exported(agenda));

        assertThat(JsonPath.<List<String>>read(document, "$[0].statusHistory[*].cancellationOrigin"))
                .containsExactly(null, "AGENDA");
        assertThat(JsonPath.<List<String>>read(document, "$[1].statusHistory[*].toStatus"))
                .containsExactly("SCHEDULED", "CANCELLED");
        assertThat(JsonPath.<List<String>>read(document, "$[1].statusHistory[*].cancellationOrigin"))
                .containsExactly(null, null);
    }

    @Test
    void theExportHasTheseFields() {
        agenda.booked(special(agenda.booking(TEN)));
        var appointment = json.valueToTree(exported(agenda).getFirst());

        assertThat(appointment.propertyNames())
                .containsExactlyInAnyOrder(
                        "id",
                        "startsAt",
                        "endsAt",
                        "status",
                        "visitType",
                        "reason",
                        "notes",
                        "practitionerRoleId",
                        "locationId",
                        "specialCase",
                        "statusHistory",
                        "createdAt",
                        "createdBy",
                        "updatedAt");
        assertThat(appointment.get("specialCase").propertyNames())
                .containsExactlyInAnyOrder("reason", "markedBy", "markedAt");
        assertThat(appointment.get("statusHistory").get(0).propertyNames())
                .containsExactlyInAnyOrder("fromStatus", "toStatus", "changedAt", "changedBy", "cancellationOrigin");
        assertThat(transactions.call(CLINIC_B, () -> (List<?>) section().content(agenda.patient)))
                .isEmpty();
    }

    /** Only what they attended, and one nobody closed counts too. */
    @Test
    void theLastAttendedAppointmentIsTheLastCare() {
        assertThat(lastCare()).containsExactly("PATIENT_CREATED");
        String scheduled = agenda.booked(agenda.booking(TEN));
        agenda.through(scheduled, "ARRIVED", "CANCELLED");
        assertThat(lastCare()).containsExactly("PATIENT_CREATED");

        String attended = agenda.booked(agenda.booking(TEN));
        agenda.through(attended, "ARRIVED", "IN_PROGRESS");
        assertThat(lastCare()).containsExactly("APPOINTMENT_ATTENDED", "2030-03-04");

        String later = agenda.booked(agenda.booking(Instant.parse("2030-03-05T23:30:00Z")));
        agenda.through(later, "ARRIVED", "IN_PROGRESS", "FULFILLED");
        // Already the next day in Madrid, the clinic's time zone.
        assertThat(lastCare()).containsExactly("APPOINTMENT_ATTENDED", "2030-03-06");
    }

    /** One attended before the admission was recorded does not put the date earlier. */
    @Test
    void anOlderAppointmentThanTheAdmissionDoesNotCount() throws SQLException {
        String id = agenda.booked(agenda.booking(TEN));
        agenda.through(id, "ARRIVED", "IN_PROGRESS", "FULFILLED");
        startAt(id, Instant.now().minus(Duration.ofDays(30)));

        assertThat(lastCare()).containsExactly("PATIENT_CREATED");
    }

    /** The source and, for an appointment, the day. */
    private List<String> lastCare() {
        MvcTestResult result = mvc.get()
                .uri("/api/v1/clinic/patients/" + agenda.patient + "/retention")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(ADMIN).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange();
        assertThat(result).hasStatus(HttpStatus.OK);
        String source = AgendaFixture.read(result, "$.lastCareSource");
        return source.equals("APPOINTMENT_ATTENDED")
                ? List.of(source, AgendaFixture.read(result, "$.lastCareDate"))
                : List.of(source);
    }

    private List<?> exported(AgendaFixture agenda) {
        return transactions.call(CLINIC_A, () -> (List<?>) section().content(agenda.patient));
    }

    private PatientDataExportSection section() {
        return exportSections.stream()
                .filter(candidate -> candidate.name().equals("appointments"))
                .findFirst()
                .orElseThrow();
    }
}
