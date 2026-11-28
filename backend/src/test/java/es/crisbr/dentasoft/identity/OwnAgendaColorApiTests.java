package es.crisbr.dentasoft.identity;

import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsOwner;
import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.TestTokens;
import es.crisbr.dentasoft.audit.AuditLogDatabase;
import es.crisbr.dentasoft.audit.AuditLogDatabase.StoredEntry;
import es.crisbr.dentasoft.shared.ApiSecurity;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * {@code /api/v1/clinic/practitioner-roles/me/agenda-color} with real tokens (M02-T10): only {@code ODONTOLOGO} and
 * {@code HIGIENISTA}, only on the record linked to their own user, only its colour, and audited.
 */
@IntegrationTest
@AutoConfigureMockMvc
class OwnAgendaColorApiTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000013a1");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000013a2");
    private static final UUID OTHER_DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000013a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000013a4");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000013a5");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000013a6");
    private static final List<UUID> USERS = List.of(ADMIN, DENTIST, OTHER_DENTIST, HYGIENIST, RECEPTIONIST, BILLING);
    private static final String PATH = "/api/v1/clinic/practitioner-roles";
    private static final String OWN = PATH + "/me/agenda-color";

    /** Licence numbers that never repeat: two active records of a clinic never share one (V012). */
    private static final AtomicInteger LICENSES = new AtomicInteger(1000);

    /** The record as stored, but for the colour, the version and the time of the last change. */
    private static final String ROW_WITHOUT_COLOUR =
            "SELECT concat_ws('|', tenant_id, user_id, display_name, specialty,"
                    + " license_province, license_number, status, created_at, created_by) FROM practitioner_role WHERE id = ?";

    @Autowired
    private MockMvcTester mvc;

    private UUID dentistsRecord;
    private UUID otherDentistsRecord;

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        for (UUID user : USERS) {
            IdentityTestDatabase.insertUser(user);
        }
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, DENTIST, ClinicRole.ODONTOLOGO, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, OTHER_DENTIST, ClinicRole.ODONTOLOGO, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, HYGIENIST, ClinicRole.HIGIENISTA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, RECEPTIONIST, ClinicRole.RECEPCION, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, BILLING, ClinicRole.FACTURACION, true);
        dentistsRecord = insertPractitioner(DENTIST, "ORTHODONTICS", "ACTIVE");
        otherDentistsRecord = insertPractitioner(OTHER_DENTIST, "ENDODONTICS", "ACTIVE");
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("practitioner_role", "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @Test
    void aDentistChangesTheColourOfTheirOwnRecordAndTheChangeIsAudited() throws SQLException {
        MvcTestResult own = get(OWN, DENTIST);
        assertThat(own).hasStatusOk();
        assertThat(own).bodyJson().extractingPath("$.practitionerId").isEqualTo(dentistsRecord.toString());
        assertThat(own).bodyJson().extractingPath("$.agendaColor").isEqualTo("#1E88E5");
        assertThat(own).bodyJson().extractingPath("$.version").isEqualTo(0);

        MvcTestResult changed = put(OWN, DENTIST, "{\"agendaColor\":\"#43A047\",\"version\":0}");

        assertThat(changed).hasStatusOk();
        assertThat(changed).bodyJson().extractingPath("$.agendaColor").isEqualTo("#43A047");
        assertThat(changed).bodyJson().extractingPath("$.version").isEqualTo(1);
        assertThat(get(PATH + "/" + dentistsRecord, ADMIN))
                .bodyJson()
                .extractingPath("$.agendaColor")
                .isEqualTo("#43A047");
        List<StoredEntry> entries = AuditLogDatabase.entries(CLINIC_A, dentistsRecord);
        assertThat(entries).extracting(StoredEntry::action).containsExactly("UPDATE");
        assertThat(entries.getFirst().entityType()).isEqualTo("PRACTITIONER_ROLE");
        assertThat(entries.getFirst().actorId()).isEqualTo(DENTIST);
        assertThat(entries.getFirst().outcome()).isEqualTo("SUCCESS");
    }

    @Test
    void aHygienistChangesTheirsToo() throws SQLException {
        UUID record = insertPractitioner(HYGIENIST, "DENTAL_HYGIENE", "ACTIVE");

        assertThat(put(OWN, HYGIENIST, "{\"agendaColor\":\"#8E24AA\",\"version\":0}"))
                .hasStatusOk();

        assertThat(colourOf(record)).isEqualTo("#8E24AA");
    }

    /** The administrator changes any colour, but through the record's own endpoint, with the rest of its data. */
    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "RECEPTIONIST", "BILLING"})
    void otherRolesHaveNoOwnColour(String who) throws SQLException {
        UUID user = switch (who) {
            case "ADMIN" -> ADMIN;
            case "RECEPTIONIST" -> RECEPTIONIST;
            default -> BILLING;
        };

        assertThat(get(OWN, user)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(put(OWN, user, "{\"agendaColor\":\"#43A047\",\"version\":0}"))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(colourOf(dentistsRecord)).isEqualTo("#1E88E5");
    }

    @Test
    void aDentistCannotChangeAnotherRecordsColour() throws SQLException {
        String otherRecord =
                "{\"displayName\":\"Dra. Pruebas\",\"specialty\":\"ENDODONTICS\",\"licenseProvince\":\"28\","
                        + "\"licenseNumber\":\"28-2000\",\"agendaColor\":\"#43A047\",\"version\":0}";

        assertThat(put(PATH + "/" + otherDentistsRecord, DENTIST, otherRecord)).hasStatus(HttpStatus.FORBIDDEN);

        assertThat(colourOf(otherDentistsRecord)).isEqualTo("#1E88E5");
        assertThat(AuditLogDatabase.entries(CLINIC_A, otherDentistsRecord)).isEmpty();
    }

    /** Whatever else the body carries, only the colour changes: the request has no other field. */
    @Test
    void nothingButTheColourOfTheOwnRecordChanges() throws SQLException {
        String before = rowWithoutColour(dentistsRecord);

        assertThat(put(
                        OWN,
                        DENTIST,
                        "{\"agendaColor\":\"#43A047\",\"version\":0,\"displayName\":\"Otro nombre\","
                                + "\"specialty\":\"ORAL_SURGERY\",\"status\":\"INACTIVE\",\"userId\":\""
                                + OTHER_DENTIST + "\",\"licenseNumber\":\"9999\",\"practitionerId\":\""
                                + otherDentistsRecord + "\"}"))
                .hasStatusOk();

        assertThat(colourOf(dentistsRecord)).isEqualTo("#43A047");
        assertThat(rowWithoutColour(dentistsRecord)).isEqualTo(before);
        assertThat(colourOf(otherDentistsRecord)).isEqualTo("#1E88E5");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"agendaColor\":\"#43a047\",\"version\":0}",
                "{\"agendaColor\":\"green\",\"version\":0}",
                "{\"agendaColor\":\"#43A047FF\",\"version\":0}",
                "{\"agendaColor\":null,\"version\":0}",
                "{\"version\":0}",
                "{\"agendaColor\":\"#43A047\"}",
                "{\"agendaColor\":\"#43A047\",\"version\":-1}"
            })
    void invalidChangesAreRefused(String body) throws SQLException {
        assertThat(put(OWN, DENTIST, body)).hasStatus(HttpStatus.BAD_REQUEST);

        assertThat(colourOf(dentistsRecord)).isEqualTo("#1E88E5");
    }

    @Test
    void aStaleVersionIsAConflict() throws SQLException {
        assertThat(put(OWN, DENTIST, "{\"agendaColor\":\"#43A047\",\"version\":0}"))
                .hasStatusOk();

        assertThat(put(OWN, DENTIST, "{\"agendaColor\":\"#8E24AA\",\"version\":0}"))
                .hasStatus(HttpStatus.CONFLICT);
        assertThat(colourOf(dentistsRecord)).isEqualTo("#43A047");
    }

    /** Someone who works in two clinics changes the record of the active clinic, never the other one's. */
    @Test
    void onlyTheOwnRecordOfTheActiveClinicChanges() throws SQLException {
        IdentityTestDatabase.insertMembership(CLINIC_B, DENTIST, ClinicRole.ODONTOLOGO, true);
        UUID recordInB = insertPractitioner(CLINIC_B, DENTIST, "ORTHODONTICS", "ACTIVE");

        assertThat(put(OWN, DENTIST, "{\"agendaColor\":\"#43A047\",\"version\":0}"))
                .hasStatusOk();

        assertThat(colourOf(dentistsRecord)).isEqualTo("#43A047");
        assertThat(colourOf(CLINIC_B, recordInB)).isEqualTo("#1E88E5");
    }

    /** Without an active record of their own, there is no colour to change: a deactivated one stays as it was. */
    @Test
    void withoutAnActiveRecordOfTheirOwnThereIsNothingToChange() throws SQLException {
        UUID inactive = insertPractitioner(HYGIENIST, "DENTAL_HYGIENE", "INACTIVE");

        assertThat(get(OWN, HYGIENIST)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(put(OWN, HYGIENIST, "{\"agendaColor\":\"#43A047\",\"version\":0}"))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(colourOf(inactive)).isEqualTo("#1E88E5");
    }

    // --- Helpers ---

    private static UUID insertPractitioner(UUID user, String specialty, String status) throws SQLException {
        return insertPractitioner(CLINIC_A, user, specialty, status);
    }

    private static UUID insertPractitioner(UUID clinic, UUID user, String specialty, String status)
            throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = asOwnerIn(clinic);
                PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO practitioner_role (id, tenant_id, user_id, display_name, specialty,"
                                + " license_province, license_number, agenda_color, status, created_at, updated_at)"
                                + " VALUES (?, ?, ?, 'Dra. Pruebas', ?, '28', ?, '#1E88E5', ?, now(), now())")) {
            statement.setObject(1, id);
            statement.setObject(2, clinic);
            statement.setObject(3, user);
            statement.setString(4, specialty);
            statement.setString(5, "28-" + LICENSES.incrementAndGet());
            statement.setString(6, status);
            statement.executeUpdate();
        }
        return id;
    }

    private static @Nullable String colourOf(UUID record) throws SQLException {
        return colourOf(CLINIC_A, record);
    }

    private static @Nullable String colourOf(UUID clinic, UUID record) throws SQLException {
        return readText(clinic, "SELECT agenda_color FROM practitioner_role WHERE id = ?", record)
                .orElse(null);
    }

    private static String rowWithoutColour(UUID record) throws SQLException {
        return readText(CLINIC_A, ROW_WITHOUT_COLOUR, record).orElseThrow();
    }

    private static Optional<String> readText(UUID clinic, String sql, UUID record) throws SQLException {
        try (Connection connection = asOwnerIn(clinic);
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, record);
            try (var result = statement.executeQuery()) {
                return result.next() ? Optional.ofNullable(result.getString(1)) : Optional.empty();
            }
        }
    }

    private static Connection asOwnerIn(UUID clinic) throws SQLException {
        Connection connection = connectAsOwner();
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
            statement.setString(1, clinic.toString());
            statement.execute();
        }
        return connection;
    }

    private MvcTestResult get(String path, UUID user) {
        return mvc.get()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange();
    }

    private MvcTestResult put(String path, UUID user, String body) {
        return mvc.put()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }
}
