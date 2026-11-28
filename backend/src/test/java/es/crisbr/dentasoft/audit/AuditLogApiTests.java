package es.crisbr.dentasoft.audit;

import static es.crisbr.dentasoft.SecurityResponses.assertForbidden;
import static es.crisbr.dentasoft.SecurityResponses.assertUnauthenticated;
import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.FakeKeycloak;
import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.TestTokens;
import es.crisbr.dentasoft.identity.ClinicRole;
import es.crisbr.dentasoft.identity.IdentityTestDatabase;
import es.crisbr.dentasoft.shared.ApiSecurity;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code GET /api/v1/clinic/audit-log} and its CSV export (M01-T09): only the clinic's {@code ADMIN_CLINICA}, only
 * the clinic's entries, the names of the users the clinic knows, and every consultation and export recorded, or
 * nothing returned.
 *
 * <p>The log can never be cleaned, and other tests write to it under the same clinics, so every test reads only what
 * was written after it began ({@code from}).
 */
@IntegrationTest
@AutoConfigureMockMvc
class AuditLogApiTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000009a1");
    private static final UUID ADMIN_B = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000009b1");
    private static final String PATH = "/api/v1/clinic/audit-log";

    /** Every endpoint of the module; {@link #coversEveryEndpointOfTheModule} keeps the list complete. */
    private static final List<String> ENDPOINTS = List.of(PATH, PATH + "/export");

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private FakeKeycloak keycloak;

    @Autowired
    private ObjectMapper json;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private final List<UUID> users = new ArrayList<>(List.of(ADMIN, ADMIN_B));
    private final Map<ClinicRole, UUID> members = new LinkedHashMap<>();
    private UUID dentist;
    private Instant start;

    @BeforeEach
    void seed() throws SQLException {
        keycloak.reset();
        TenancyTestDatabase.insertClinic(TestData.CLINIC_A, "ACTIVE");
        TenancyTestDatabase.insertClinic(TestData.CLINIC_B, "ACTIVE");
        dentist = keycloak.addUser("dentista@clinica-a.test", "Dentista", "Pruebas", true, List.of());
        users.add(dentist);
        for (UUID user : users) {
            IdentityTestDatabase.insertUser(user);
        }
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        IdentityTestDatabase.insertMembership(CLINIC_B, ADMIN_B, ClinicRole.ADMIN_CLINICA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, dentist, ClinicRole.ODONTOLOGO, true);
        for (ClinicRole role : ClinicRole.values()) {
            if (role != ClinicRole.ADMIN_CLINICA) {
                UUID member = UUID.randomUUID();
                IdentityTestDatabase.insertUser(member);
                IdentityTestDatabase.insertMembership(CLINIC_A, member, role, true);
                members.put(role, member);
                users.add(member);
            }
        }
        // The entries take the database's time, which may differ a little from the test's.
        start = AuditLogDatabase.now();
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("clinic_membership"));
        keycloak.users().forEach(user -> users.add(user.id()));
        IdentityTestDatabase.deleteUsers(users);
    }

    @Test
    void theAdministratorReadsTheEntriesOfTheirClinicOnlyNewestFirst() throws Exception {
        UUID location = UUID.randomUUID();
        UUID clinicChange = UUID.randomUUID();
        UUID otherClinic = UUID.randomUUID();
        AuditLogDatabase.insertEntry(CLINIC_A, "USER", dentist, "UPDATE", "LOCATION", location);
        AuditLogDatabase.insertEntry(CLINIC_A, "SYSTEM", null, "CREATE", "CLINIC", clinicChange);
        AuditLogDatabase.insertEntry(CLINIC_B, "USER", ADMIN_B, "UPDATE", "LOCATION", otherClinic);

        MvcTestResult result = list(ADMIN, "from=" + start);

        assertThat(result).hasStatusOk();
        JsonNode content = body(result).get("content");
        assertThat(entityIds(content)).containsExactly(clinicChange.toString(), location.toString());
        JsonNode system = content.get(0);
        assertThat(system.get("actorType").asString()).isEqualTo("SYSTEM");
        assertThat(system.get("actorId").isNull()).isTrue();
        assertThat(system.get("actorName").isNull()).isTrue();
        assertThat(system.get("action").asString()).isEqualTo("CREATE");
        assertThat(system.get("entityType").asString()).isEqualTo("CLINIC");
        assertThat(system.get("outcome").asString()).isEqualTo("SUCCESS");
        assertThat(system.get("occurredAt").asString()).isNotBlank();
        JsonNode user = content.get(1);
        assertThat(user.get("actorId").asString()).isEqualTo(dentist.toString());
        assertThat(user.get("actorName").asString()).isEqualTo("Dentista Pruebas");
        assertThat(user.get("actorEmail").asString()).isEqualTo("dentista@clinica-a.test");
        assertThat(body(result).at("/page/totalElements").asLong()).isEqualTo(2);

        MvcTestResult otherAdministrator = list(ADMIN_B, CLINIC_B, "from=" + start);
        assertThat(entityIds(body(otherAdministrator).get("content"))).containsExactly(otherClinic.toString());
    }

    @Test
    void eachFilterNarrowsTheEntries() throws Exception {
        UUID dentistUpdate = UUID.randomUUID();
        UUID systemCreate = UUID.randomUUID();
        UUID adminDelete = UUID.randomUUID();
        AuditLogDatabase.insertEntry(CLINIC_A, "USER", dentist, "UPDATE", "LOCATION", dentistUpdate);
        AuditLogDatabase.insertEntry(CLINIC_A, "SYSTEM", null, "CREATE", "CLINIC", systemCreate);
        Instant middle = AuditLogDatabase.now();
        AuditLogDatabase.insertEntry(CLINIC_A, "USER", ADMIN, "DELETE", "HOURS_OF_OPERATION", adminDelete);

        assertThat(ids(ADMIN, "from=" + start + "&actorId=" + dentist)).containsExactly(dentistUpdate.toString());
        assertThat(ids(ADMIN, "from=" + start + "&action=CREATE")).containsExactly(systemCreate.toString());
        assertThat(ids(ADMIN, "from=" + start + "&entityType=HOURS_OF_OPERATION"))
                .containsExactly(adminDelete.toString());
        assertThat(ids(ADMIN, "from=" + middle))
                .contains(adminDelete.toString())
                .doesNotContain(dentistUpdate.toString(), systemCreate.toString());
        assertThat(ids(ADMIN, "from=" + start + "&to=" + middle + "&entityType=LOCATION"))
                .containsExactly(dentistUpdate.toString());
    }

    /** The port never tells the name of someone the clinic does not know, nor of an invitation not accepted yet. */
    @Test
    void namesComeOnlyForPeopleWhoAcceptedTheClinicsInvitation() throws Exception {
        UUID stranger = keycloak.addUser("de-otra-clinica@clinica-b.test", "Otra", "Persona", true, List.of());
        UUID invited = keycloak.addUser("invitada@clinica-a.test", "Invitada", "Pruebas", false, List.of());
        IdentityTestDatabase.insertUser(stranger);
        IdentityTestDatabase.insertUser(invited);
        IdentityTestDatabase.insertInvitation(CLINIC_A, invited, ClinicRole.RECEPCION);
        AuditLogDatabase.insertEntry(CLINIC_A, "USER", stranger, "UPDATE", "LOCATION", UUID.randomUUID());
        AuditLogDatabase.insertEntry(CLINIC_A, "USER", invited, "UPDATE", "LOCATION", UUID.randomUUID());

        JsonNode content = body(list(ADMIN, "from=" + start)).get("content");

        assertThat(content).hasSize(2).allSatisfy(entry -> {
            assertThat(entry.get("actorId").isNull()).isFalse();
            assertThat(entry.get("actorName").isNull()).isTrue();
            assertThat(entry.get("actorEmail").isNull()).isTrue();
        });
    }

    /** S9: without Keycloak the entries still come, with the ids alone; the consultation is still recorded. */
    @Test
    void withoutKeycloakTheEntriesComeWithTheIdsAlone() throws Exception {
        UUID location = UUID.randomUUID();
        AuditLogDatabase.insertEntry(CLINIC_A, "USER", dentist, "UPDATE", "LOCATION", location);
        keycloak.failNext("GET", "/users", 503);
        long before = consultations(ADMIN, "SUCCESS");

        MvcTestResult result = list(ADMIN, "from=" + start);

        assertThat(result).hasStatusOk();
        JsonNode entry = body(result).get("content").get(0);
        assertThat(entry.get("entityId").asString()).isEqualTo(location.toString());
        assertThat(entry.get("actorId").asString()).isEqualTo(dentist.toString());
        assertThat(entry.get("actorName").isNull()).isTrue();
        assertThat(entry.get("actorEmail").isNull()).isTrue();
        assertThat(consultations(ADMIN, "SUCCESS")).isEqualTo(before + 1);
    }

    @Test
    void everyConsultationIsRecordedUnderTheClinic() throws Exception {
        long before = consultations(ADMIN, "SUCCESS");

        assertThat(list(ADMIN, "from=" + start)).hasStatusOk();

        assertThat(consultations(ADMIN, "SUCCESS")).isEqualTo(before + 1);
        assertThat(AuditLogDatabase.entries(CLINIC_B, CLINIC_A)).isEmpty();
    }

    /** If the consultation cannot be recorded, nothing read goes out. */
    @Test
    void anUnrecordedConsultationReturnsNothing() throws Exception {
        UUID location = UUID.randomUUID();
        AuditLogDatabase.insertEntry(CLINIC_A, "USER", dentist, "UPDATE", "LOCATION", location);
        List<MvcTestResult> results = new ArrayList<>();

        AuditLogDatabase.withoutApplicationInsert(() -> results.add(list(ADMIN, "from=" + start)));

        assertThat(results.getFirst()).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(results.getFirst().getResponse().getContentAsString())
                .doesNotContain(location.toString())
                .doesNotContain(dentist.toString());
    }

    @ParameterizedTest
    @EnumSource(value = ClinicRole.class, names = "ADMIN_CLINICA", mode = EnumSource.Mode.EXCLUDE)
    void noOtherRoleConsultsTheLogAndTheAttemptIsRecorded(ClinicRole role) throws Exception {
        UUID member = members.get(role);

        assertForbidden(list(member, "from=" + start));

        assertThat(consultations(member, "DENIED")).isOne();
        assertThat(consultations(member, "SUCCESS")).isZero();
    }

    /** Every endpoint of the module is in {@link #ENDPOINTS}, so the security tests below reach it. */
    @Test
    void coversEveryEndpointOfTheModule() {
        Set<String> mapped = mappings.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getValue()
                        .getBeanType()
                        .getPackageName()
                        .startsWith(AuditLogApiTests.class.getPackageName() + "."))
                .flatMap(entry -> entry.getKey().getMethodsCondition().getMethods().stream()
                        .flatMap(method ->
                                entry.getKey().getPatternValues().stream().map(pattern -> method + " " + pattern)))
                .collect(Collectors.toSet());

        assertThat(mapped)
                .containsExactlyInAnyOrderElementsOf(
                        ENDPOINTS.stream().map(path -> "GET " + path).toList());
    }

    /** A platform administrator is no member of the clinic: the active-clinic filter turns them away first. */
    @ParameterizedTest
    @MethodSource("endpoints")
    void aPlatformAdministratorCannotConsultAClinicsLog(String path) {
        assertForbidden(mvc.get()
                .uri(path)
                .header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.platformAdmin(UUID.randomUUID()).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange());
    }

    @ParameterizedTest
    @MethodSource("endpoints")
    void withoutATokenNothingIsRead(String path) {
        assertUnauthenticated(mvc.get()
                .uri(path)
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange());
    }

    static List<String> endpoints() {
        return ENDPOINTS;
    }

    @Test
    void aPeriodThatEndsBeforeItBeginsIsRejected() {
        MvcTestResult result = list(ADMIN, "from=" + start + "&to=" + start.minus(1, ChronoUnit.DAYS));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Periodo no válido");
    }

    /**
     * Every consultation adds an entry, which would push the older ones down a page: a list read up to a fixed {@code
     * to}, as the screen does, pages without repeating or skipping any. {@code to} itself is left out.
     */
    @Test
    void pagesUpToAFixedEndNeitherRepeatNorSkipEntries() throws Exception {
        List<String> stored = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            UUID entity = UUID.randomUUID();
            AuditLogDatabase.insertEntry(CLINIC_A, "SYSTEM", null, "UPDATE", "LOCATION", entity);
            stored.addFirst(entity.toString());
        }
        Instant end = AuditLogDatabase.now();
        AuditLogDatabase.insertEntry(CLINIC_A, "SYSTEM", null, "UPDATE", "LOCATION", UUID.randomUUID());
        String query = "from=" + start + "&to=" + end + "&size=2&page=";

        List<String> read = new ArrayList<>(ids(ADMIN, query + 0));
        read.addAll(ids(ADMIN, query + 1));

        assertThat(read).containsExactlyElementsOf(stored);
    }

    @Test
    void theOrderIsFixed() {
        assertThat(list(ADMIN, "sort=action,asc")).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void pagesAreCutToTheLargestSize() throws Exception {
        MvcTestResult result = list(ADMIN, "size=1000");

        assertThat(result).hasStatusOk();
        assertThat(body(result).at("/page/size").asInt()).isEqualTo(100);
    }

    // --- Export ---

    /** S8: the file leaves the application, so users go by name and id, never by email. */
    @Test
    void theExportHoldsTheNameAndIdOfEachUserButNotTheirEmail() throws Exception {
        UUID location = UUID.randomUUID();
        UUID otherClinic = UUID.randomUUID();
        AuditLogDatabase.insertEntry(CLINIC_A, "USER", dentist, "UPDATE", "LOCATION", location);
        AuditLogDatabase.insertEntry(CLINIC_B, "USER", ADMIN_B, "UPDATE", "LOCATION", otherClinic);

        MvcTestResult result = export(ADMIN, "from=" + start);

        assertThat(result)
                .hasStatusOk()
                .hasHeader(HttpHeaders.CONTENT_TYPE, "text/csv;charset=UTF-8")
                .hasHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"registro-de-auditoria.csv\"");
        List<String> lines = csvLines(result);
        assertThat(lines.getFirst()).startsWith("Fecha (UTC);Tipo de actor;Id del usuario;Usuario;");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(1))
                .contains(";Usuario;" + dentist + ";Dentista Pruebas;Modificación;Gabinete;" + location + ";Correcto;");
        assertThat(String.join("\n", lines))
                .doesNotContain("dentista@clinica-a.test")
                .doesNotContain(otherClinic.toString());
    }

    /** S9: without Keycloak the export still comes, with the ids and a placeholder for each name. */
    @Test
    void withoutKeycloakTheExportComesWithTheIdsAlone() throws Exception {
        AuditLogDatabase.insertEntry(CLINIC_A, "USER", dentist, "UPDATE", "LOCATION", UUID.randomUUID());
        keycloak.failNext("GET", "/users", 503);
        long before = exports(ADMIN, "SUCCESS");

        MvcTestResult result = export(ADMIN, "from=" + start);

        assertThat(result).hasStatusOk();
        assertThat(csvLines(result).get(1)).contains(";Usuario;" + dentist + ";nombre no disponible;");
        assertThat(exports(ADMIN, "SUCCESS")).isEqualTo(before + 1);
    }

    @Test
    void everyExportIsRecordedApartFromTheConsultations() throws Exception {
        long exportsBefore = exports(ADMIN, "SUCCESS");
        long consultationsBefore = consultations(ADMIN, "SUCCESS");

        assertThat(export(ADMIN, "from=" + start)).hasStatusOk();

        assertThat(exports(ADMIN, "SUCCESS")).isEqualTo(exportsBefore + 1);
        assertThat(consultations(ADMIN, "SUCCESS")).isEqualTo(consultationsBefore);
    }

    @Test
    void anUnrecordedExportReturnsNothing() throws Exception {
        UUID location = UUID.randomUUID();
        AuditLogDatabase.insertEntry(CLINIC_A, "USER", dentist, "UPDATE", "LOCATION", location);
        List<MvcTestResult> results = new ArrayList<>();

        AuditLogDatabase.withoutApplicationInsert(() -> results.add(export(ADMIN, "from=" + start)));

        assertThat(results.getFirst()).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(results.getFirst().getResponse().getContentAsString()).doesNotContain(location.toString());
    }

    @ParameterizedTest
    @EnumSource(value = ClinicRole.class, names = "ADMIN_CLINICA", mode = EnumSource.Mode.EXCLUDE)
    void noOtherRoleExportsTheLogAndTheAttemptIsRecorded(ClinicRole role) throws Exception {
        UUID member = members.get(role);

        assertForbidden(export(member, "from=" + start));

        assertThat(exports(member, "DENIED")).isOne();
    }

    /** Beyond the limit the export is refused, as a problem the screen can show, whatever the request accepts. */
    @Test
    void anExportBeyondTheLimitIsRefused() throws Exception {
        AuditLogDatabase.insertEntries(CLINIC_A, 10_001, "LOCATION", UUID.randomUUID());
        long before = exports(ADMIN, "SUCCESS");

        MvcTestResult tooMany = export(ADMIN, "from=" + start);
        // Nothing was handed out, so nothing is recorded as exported (ADR 0012: only reads that return, or denials).
        assertThat(exports(ADMIN, "SUCCESS")).isEqualTo(before);
        assertThat(tooMany).hasStatus(HttpStatus.BAD_REQUEST).hasContentType("application/problem+json");
        assertThat(tooMany).bodyJson().extractingPath("$.title").isEqualTo("Demasiadas entradas");
        assertThat(tooMany)
                .bodyJson()
                .extractingPath("$.detail")
                .isEqualTo("La exportación admite como mucho 10.000 entradas. Acota el periodo o añade filtros.");

        AuditLogDatabase.insertEntry(CLINIC_A, "SYSTEM", null, "CREATE", "CLINIC", UUID.randomUUID());
        assertThat(csvLines(export(ADMIN, "from=" + start + "&entityType=CLINIC")))
                .hasSize(2);
    }

    @Test
    void anExportForAPeriodThatEndsBeforeItBeginsIsRejected() {
        MvcTestResult result = export(ADMIN, "from=" + start + "&to=" + start.minus(1, ChronoUnit.DAYS));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType("application/problem+json");
    }

    private MvcTestResult list(UUID user, String query) {
        return list(user, CLINIC_A, query);
    }

    private MvcTestResult list(UUID user, UUID clinic, String query) {
        return mvc.get()
                .uri(PATH + "?" + query)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .exchange();
    }

    private MvcTestResult export(UUID user, String query) {
        return mvc.get()
                .uri(PATH + "/export?" + query)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .header(HttpHeaders.ACCEPT, "text/csv")
                .exchange();
    }

    /** The lines of a CSV export, after its byte order mark. */
    private static List<String> csvLines(MvcTestResult result) {
        byte[] file = result.getResponse().getContentAsByteArray();
        assertThat(file).startsWith((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
        return new String(file, 3, file.length - 3, StandardCharsets.UTF_8)
                .lines()
                .toList();
    }

    /** Exports of clinic A's log by {@code user} with {@code outcome}. */
    private static long exports(UUID user, String outcome) throws SQLException {
        return recorded("AUDIT_LOG_EXPORT", user, outcome);
    }

    private List<String> ids(UUID user, String query) throws Exception {
        MvcTestResult result = list(user, query);
        assertThat(result).hasStatusOk();
        return entityIds(body(result).get("content"));
    }

    private JsonNode body(MvcTestResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private static List<String> entityIds(JsonNode content) {
        List<String> ids = new ArrayList<>();
        content.forEach(entry -> ids.add(entry.get("entityId").asString()));
        return ids;
    }

    /** Consultations of clinic A's log by {@code user} with {@code outcome}. */
    private static long consultations(UUID user, String outcome) throws SQLException {
        return recorded("AUDIT_LOG", user, outcome);
    }

    private static long recorded(String entityType, UUID user, String outcome) throws SQLException {
        return AuditLogDatabase.entries(CLINIC_A, CLINIC_A).stream()
                .filter(entry -> entityType.equals(entry.entityType()))
                .filter(entry -> "READ".equals(entry.action()))
                .filter(entry -> user.equals(entry.actorId()))
                .filter(entry -> outcome.equals(entry.outcome()))
                .collect(Collectors.counting());
    }
}
