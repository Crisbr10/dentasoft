package app.dentasoft;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * The enumerations of the API are closed lists (#167): only the exact name of a constant is accepted, never its
 * position, whether a number ({@code 1}) or a string holding one ({@code "1"}). Any other value is the generic 400,
 * which repeats neither the value sent nor the internal message, so nothing the client sends comes back to it.
 */
@IntegrationTest
@AutoConfigureMockMvc
class EnumValuesApiTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-000000016701");

    /** Never a name of any enumeration, so it can only appear in a response that repeats what was sent. */
    private static final String PROBE = "ZQX-probe-167";

    private static final List<String> POSITIONS = List.of("\"1\"", "1", "\"0\"", "0", "\"-1\"");

    /**
     * Each body or query enumeration, with an endpoint that reads it and one valid name. {@code array}: the field is a
     * list of the enumeration, and the value goes inside one; {@code platform}: the endpoint is the platform's, called
     * as a platform administrator without a clinic.
     */
    private record EnumInput(
            HttpMethod method,
            String path,
            String field,
            String validName,
            boolean query,
            boolean array,
            boolean platform) {

        EnumInput(HttpMethod method, String path, String field, String validName, boolean query) {
            this(method, path, field, validName, query, false, false);
        }

        static EnumInput list(HttpMethod method, String path, String field, String validName) {
            return new EnumInput(method, path, field, validName, false, true, false);
        }
    }

    private static final List<EnumInput> INPUTS = List.of(
            EnumInput.list(HttpMethod.POST, "/api/v1/clinic/users/invitations", "roles", "RECEPCION"),
            EnumInput.list(
                    HttpMethod.PUT, "/api/v1/clinic/users/" + UUID.randomUUID() + "/roles", "roles", "RECEPCION"),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/platform/clinics/" + UUID.randomUUID() + "/admin-invitation",
                    "additionalRoles",
                    "ODONTOLOGO",
                    false,
                    true,
                    true),
            new EnumInput(HttpMethod.POST, "/api/v1/clinic/practitioner-roles", "specialty", "ORTHODONTICS", false),
            new EnumInput(
                    HttpMethod.PUT,
                    "/api/v1/clinic/practitioner-roles/" + UUID.randomUUID(),
                    "specialty",
                    "ORTHODONTICS",
                    false),
            new EnumInput(HttpMethod.POST, "/api/v1/clinic/patients", "sex", "FEMALE", false),
            new EnumInput(HttpMethod.PUT, "/api/v1/clinic/patients/" + UUID.randomUUID(), "sex", "FEMALE", false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/allergies",
                    "severity",
                    "SEVERE",
                    false),
            new EnumInput(
                    HttpMethod.PUT,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/allergies/" + UUID.randomUUID(),
                    "severity",
                    "SEVERE",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/allergies/" + UUID.randomUUID() + "/withdrawal",
                    "reason",
                    "RESOLVED",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/legal-holds",
                    "reason",
                    "CLAIM",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patient-erasures/" + UUID.randomUUID() + "/legal-export",
                    "reason",
                    "AUTHORITY_REQUEST",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/consents/grants",
                    "purpose",
                    "MARKETING",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/consents/grants",
                    "channel",
                    "EMAIL",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/consents/grants",
                    "obtainedVia",
                    "IN_PERSON",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/consents/revocations",
                    "purpose",
                    "MARKETING",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/consents/revocations",
                    "channel",
                    "WHATSAPP",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/consents/revocations",
                    "obtainedVia",
                    "PHONE",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/deactivation",
                    "reason",
                    "DECEASED",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/reactivation",
                    "reason",
                    "PATIENT_RETURNED",
                    false),
            new EnumInput(HttpMethod.POST, "/api/v1/clinic/patients/search", "status", "ALL", false),
            new EnumInput(HttpMethod.POST, "/api/v1/clinic/consent-texts", "purpose", "MARKETING", false),
            new EnumInput(HttpMethod.PUT, "/api/v1/clinic/consent-purposes", "purpose", "MARKETING", false),
            new EnumInput(HttpMethod.PUT, "/api/v1/me/language", "language", "ES", false),
            new EnumInput(HttpMethod.PUT, "/api/v1/clinic/preferences", "agendaView", "WEEK", false),
            new EnumInput(HttpMethod.PUT, "/api/v1/clinic/preferences", "agendaColorBy", "STATUS", false),
            new EnumInput(HttpMethod.PUT, "/api/v1/clinic/settings", "defaultAgendaView", "WEEK", false),
            new EnumInput(HttpMethod.GET, "/api/v1/clinic/practitioner-roles", "status", "ACTIVE", true),
            new EnumInput(HttpMethod.GET, "/api/v1/clinic/locations", "status", "ACTIVE", true),
            new EnumInput(HttpMethod.GET, "/api/v1/clinic/audit-log", "action", "READ", true),
            new EnumInput(HttpMethod.GET, "/api/v1/clinic/audit-log", "entityType", "LOCATION", true),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/documents/" + UUID.randomUUID()
                            + "/deactivation",
                    "reason",
                    "DUPLICATE",
                    false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/documents",
                    "category",
                    "CONSENT",
                    true),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/documents/" + UUID.randomUUID()
                            + "/download-url",
                    "disposition",
                    "INLINE",
                    true),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/patients/" + UUID.randomUUID() + "/documents/" + UUID.randomUUID()
                            + "/download-url",
                    "lifetime",
                    "DEFAULT",
                    true),
            new EnumInput(HttpMethod.POST, "/api/v1/clinic/appointments", "visitType", "CHECK_UP", false),
            new EnumInput(
                    HttpMethod.POST,
                    "/api/v1/clinic/appointments/" + UUID.randomUUID() + "/status",
                    "status",
                    "CONFIRMED",
                    false),
            new EnumInput(HttpMethod.GET, "/api/v1/clinic/appointments", "status", "CONFIRMED", true),
            new EnumInput(HttpMethod.GET, "/api/v1/clinic/appointments", "visitType", "CHECK_UP", true),
            new EnumInput(HttpMethod.POST, "/api/v1/clinic/practitioner-schedules", "dayOfWeek", "MONDAY", false),
            new EnumInput(HttpMethod.POST, "/api/v1/clinic/agenda-blocks", "scope", "CLINIC", false),
            new EnumInput(HttpMethod.POST, "/api/v1/clinic/agenda-blocks", "reason", "HOLIDAY", false),
            new EnumInput(
                    HttpMethod.PUT, "/api/v1/clinic/agenda-blocks/" + UUID.randomUUID(), "reason", "HOLIDAY", false),
            new EnumInput(
                    HttpMethod.GET,
                    "/api/v1/clinic/available-slots?from=2030-03-04&to=2030-03-04&durationMinutes=30",
                    "band",
                    "MORNING",
                    true));

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JsonMapper json;

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        IdentityTestDatabase.insertUser(ADMIN);
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        // The platform creates every clinic with its settings.
        try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                PreparedStatement session =
                        connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)");
                PreparedStatement settings = connection.prepareStatement(
                        "INSERT INTO clinic_settings (id, tenant_id, created_at, updated_at)"
                                + " VALUES (gen_random_uuid(), ?, now(), now())")) {
            session.setString(1, CLINIC_A.toString());
            session.execute();
            settings.setObject(1, CLINIC_A);
            settings.executeUpdate();
        }
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(
                List.of("user_clinic_preference", "consent_purpose_setting", "clinic_settings", "clinic_membership"));
        IdentityTestDatabase.deleteUsers(List.of(ADMIN));
    }

    static Stream<Arguments> positions() {
        return INPUTS.stream().flatMap(input -> POSITIONS.stream().map(value -> Arguments.of(input, value)));
    }

    static Stream<EnumInput> inputs() {
        return INPUTS.stream();
    }

    @ParameterizedTest(name = "{0} = {1}")
    @MethodSource("positions")
    void aPositionIsNotAValue(EnumInput input, String value) throws UnsupportedEncodingException {
        assertGenericBadRequest(send(input, value), input);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("inputs")
    void anUnknownValueIsNotRepeatedInTheResponse(EnumInput input) throws UnsupportedEncodingException {
        assertGenericBadRequest(send(input, "\"" + PROBE + "\""), input);
    }

    /** The control: the exact name is read, so the 400s above come from the value and not from the request. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("inputs")
    void theExactNameIsRead(EnumInput input) {
        MvcTestResult result = send(input, "\"" + input.validName() + "\"");

        assertThat(result.getResponse().getStatus()).as(input.toString()).isLessThan(500);
        if (result.getResponse().getStatus() == HttpStatus.BAD_REQUEST.value()) {
            assertThat(problem(result)).as(input.toString()).containsKey("errors");
        }
    }

    /**
     * A malformed path identifier fails the same conversion as a query parameter: the detail names the parameter and
     * never repeats the value sent.
     */
    @Test
    void aMalformedIdentifierIsNotRepeatedInTheResponse() throws UnsupportedEncodingException {
        EnumInput input = new EnumInput(HttpMethod.GET, "/api/v1/clinic/locations/" + PROBE, "id", "", false);
        MvcTestResult result = mvc.get()
                .uri(input.path())
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(ADMIN).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange();

        assertGenericBadRequest(result, input);
        assertThat(problem(result)).containsEntry("detail", "El parámetro id no tiene un valor válido.");
    }

    private void assertGenericBadRequest(MvcTestResult result, EnumInput input) throws UnsupportedEncodingException {
        assertThat(result).as(input.toString()).hasStatus(HttpStatus.BAD_REQUEST);
        Map<String, Object> problem = problem(result);
        assertThat(problem.keySet()).as(input.toString()).isSubsetOf("type", "title", "status", "detail", "instance");
        String detail = String.valueOf(problem.get("detail"));
        assertThat(detail).as(input.toString()).doesNotContain(PROBE, "\"", "'", "dentasoft", "Enum", "Cannot");
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .as(input.toString())
                .doesNotContain(PROBE, "app.dentasoft", "tools.jackson", "Exception");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> problem(MvcTestResult result) {
        try {
            return json.readValue(result.getResponse().getContentAsByteArray(), Map.class);
        } catch (RuntimeException e) {
            throw new AssertionError("Not a JSON body: " + result.getResponse().getContentType(), e);
        }
    }

    private MvcTestResult send(EnumInput input, String value) {
        MockMvcTester.MockMvcRequestBuilder request;
        if (input.query()) {
            String raw = value.startsWith("\"") ? value.substring(1, value.length() - 1) : value;
            request = mvc.method(input.method()).uri(input.path()).param(input.field(), raw);
        } else {
            String sent = input.array() ? "[" + value + "]" : value;
            request = mvc.method(input.method())
                    .uri(input.path())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"" + input.field() + "\":" + sent + "}");
        }
        if (input.platform()) {
            return request.header(
                            HttpHeaders.AUTHORIZATION,
                            TestTokens.platformAdmin(ADMIN).bearer())
                    .exchange();
        }
        return request.header(HttpHeaders.AUTHORIZATION, TestTokens.token(ADMIN).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange();
    }
}
