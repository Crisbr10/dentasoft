package app.dentasoft.identity;

import static app.dentasoft.SecurityResponses.assertForbidden;
import static app.dentasoft.TestPostgresConfiguration.connectAsOwner;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestTokens;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * {@code /api/v1/clinic/preferences} and {@code /api/v1/me/language} with real tokens (M02-T10): the preferences are
 * stored in the backend, so they follow the user to any browser; what the user did not choose comes from the clinic;
 * the agenda view and the language are closed lists; the practitioner and room are active ones of the clinic, and
 * ignored once deactivated; and nobody reaches anyone else's preferences.
 */
@IntegrationTest
@AutoConfigureMockMvc
class PreferencesApiTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000012a1");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000012a2");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000012a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000012a4");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000012a5");
    private static final List<UUID> USERS = List.of(ADMIN, DENTIST, RECEPTIONIST, HYGIENIST, BILLING);
    private static final String PATH = "/api/v1/clinic/preferences";
    private static final String SETUP_PATH = PATH + "/setup";
    private static final String LANGUAGE_PATH = "/api/v1/me/language";

    @Autowired
    private MockMvcTester mvc;

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        for (UUID user : USERS) {
            IdentityTestDatabase.insertUser(user);
        }
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, DENTIST, ClinicRole.ODONTOLOGO, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, RECEPTIONIST, ClinicRole.RECEPCION, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, HYGIENIST, ClinicRole.HIGIENISTA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, BILLING, ClinicRole.FACTURACION, true);
        insertSettings(CLINIC_A);
        insertSettings(CLINIC_B);
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "user_clinic_preference", "practitioner_role", "location", "clinic_settings", "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @Test
    void withoutChoicesTheClinicsDefaultsApply() {
        MvcTestResult preferences = get(PATH, RECEPTIONIST);

        assertThat(preferences).hasStatusOk();
        assertThat(preferences).bodyJson().extractingPath("$.chosen.agendaView").isNull();
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.chosen.defaultPractitionerId")
                .isNull();
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.chosen.defaultLocationId")
                .isNull();
        // The clinic's locale is es-ES (TestData).
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.effective.language")
                .isEqualTo("ES");
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.effective.agendaView")
                .isEqualTo("DAY");
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.effective.defaultPractitionerId")
                .isNull();
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.effective.defaultLocationId")
                .isNull();
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.chosen.agendaColorBy")
                .isNull();
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.effective.agendaColorBy")
                .isEqualTo("PRACTITIONER");
        assertThat(preferences).bodyJson().extractingPath("$.version").isNull();
    }

    /** The user's choice first, then their clinic's; another clinic's never counts (M06-T05). */
    @Test
    void theClinicsViewAppliesUntilTheUserChooses() throws SQLException {
        setClinicView(CLINIC_B, "WEEK");
        assertThat(get(PATH, DENTIST))
                .bodyJson()
                .extractingPath("$.effective.agendaView")
                .isEqualTo("DAY");

        setClinicView(CLINIC_A, "DAY_ROOM");
        MvcTestResult clinics = get(PATH, DENTIST);
        assertThat(clinics).bodyJson().extractingPath("$.chosen.agendaView").isNull();
        assertThat(clinics).bodyJson().extractingPath("$.effective.agendaView").isEqualTo("DAY_ROOM");

        put(PATH, DENTIST, preferences("DAY", null, null, null));
        assertThat(get(PATH, DENTIST))
                .bodyJson()
                .extractingPath("$.effective.agendaView")
                .isEqualTo("DAY");
        assertThat(get(PATH, RECEPTIONIST))
                .bodyJson()
                .extractingPath("$.effective.agendaView")
                .isEqualTo("DAY_ROOM");
    }

    @Test
    void theColoursFollowThePractitionerUntilTheUserChoosesTheStatus() {
        MvcTestResult saved = put(PATH, DENTIST, "{\"agendaColorBy\":\"STATUS\"}");
        assertThat(saved).hasStatusOk();
        assertThat(get(PATH, DENTIST))
                .bodyJson()
                .extractingPath("$.effective.agendaColorBy")
                .isEqualTo("STATUS");
        assertThat(get(PATH, ADMIN))
                .bodyJson()
                .extractingPath("$.effective.agendaColorBy")
                .isEqualTo("PRACTITIONER");

        assertThat(put(PATH, DENTIST, "{\"version\":0}"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.effective.agendaColorBy")
                .isEqualTo("PRACTITIONER");
    }

    /** A practitioner who has not chosen opens their own calendar. */
    @Test
    void aPractitionerWithoutChoicesGetsTheirOwnRecord() throws SQLException {
        UUID own = insertPractitioner(CLINIC_A, DENTIST, true);

        assertThat(get(PATH, DENTIST))
                .bodyJson()
                .extractingPath("$.effective.defaultPractitionerId")
                .isEqualTo(own.toString());
    }

    /** Stored in the backend: another session of the same user, as from another browser, finds them. */
    @ParameterizedTest
    @EnumSource(ClinicRole.class)
    void everyMemberSavesTheirPreferencesAndFindsThemAgain(ClinicRole role) throws SQLException {
        UUID user = userWith(role);
        UUID practitioner = insertPractitioner(CLINIC_A, null, true);
        UUID room = insertRoom(CLINIC_A, true);

        MvcTestResult saved = put(PATH, user, preferences("WEEK", practitioner, room, null));

        assertThat(saved).hasStatusOk();
        assertThat(saved).bodyJson().extractingPath("$.version").isEqualTo(0);
        MvcTestResult again = get(PATH, user);
        assertThat(again).bodyJson().extractingPath("$.chosen.agendaView").isEqualTo("WEEK");
        assertThat(again).bodyJson().extractingPath("$.effective.agendaView").isEqualTo("WEEK");
        assertThat(again)
                .bodyJson()
                .extractingPath("$.effective.defaultPractitionerId")
                .isEqualTo(practitioner.toString());
        assertThat(again)
                .bodyJson()
                .extractingPath("$.effective.defaultLocationId")
                .isEqualTo(room.toString());
    }

    @Test
    void nullsGoBackToTheClinicsDefaults() throws SQLException {
        UUID room = insertRoom(CLINIC_A, true);
        put(PATH, DENTIST, preferences("WEEK", null, room, null));

        MvcTestResult cleared = put(PATH, DENTIST, preferences(null, null, null, 0L));

        assertThat(cleared).hasStatusOk();
        assertThat(cleared).bodyJson().extractingPath("$.chosen.agendaView").isNull();
        assertThat(cleared).bodyJson().extractingPath("$.effective.agendaView").isEqualTo("DAY");
        assertThat(cleared)
                .bodyJson()
                .extractingPath("$.effective.defaultLocationId")
                .isNull();
        assertThat(cleared).bodyJson().extractingPath("$.version").isEqualTo(1);
    }

    /** A change made from another browser in the meantime is not overwritten. */
    @Test
    void aStaleVersionIsAConflict() {
        assertThat(put(PATH, DENTIST, preferences("DAY", null, null, null))).hasStatusOk();

        assertThat(put(PATH, DENTIST, preferences("WEEK", null, null, null))).hasStatus(HttpStatus.CONFLICT);
        assertThat(put(PATH, DENTIST, preferences("WEEK", null, null, 7L))).hasStatus(HttpStatus.CONFLICT);
        assertThat(get(PATH, DENTIST))
                .bodyJson()
                .extractingPath("$.chosen.agendaView")
                .isEqualTo("DAY");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"MONTH\"", "\"day\"", "\"\"", "\"1\"", "1", "\"0\""})
    void theAgendaViewIsAClosedList(String view) {
        assertThat(put(PATH, DENTIST, "{\"agendaView\":" + view + "}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(get(PATH, DENTIST)).bodyJson().extractingPath("$.version").isNull();
    }

    /** Another clinic's practitioner or room, or an inactive one, cannot be chosen: nothing is saved. */
    @Test
    void onlyActivePractitionersAndRoomsOfTheClinicMayBeChosen() throws SQLException {
        UUID otherClinicsPractitioner = insertPractitioner(CLINIC_B, null, true);
        UUID inactivePractitioner = insertPractitioner(CLINIC_A, null, false);
        UUID otherClinicsRoom = insertRoom(CLINIC_B, true);
        UUID inactiveRoom = insertRoom(CLINIC_A, false);

        for (String body : List.of(
                preferences(null, otherClinicsPractitioner, null, null),
                preferences(null, inactivePractitioner, null, null),
                preferences(null, UUID.randomUUID(), null, null),
                preferences(null, null, otherClinicsRoom, null),
                preferences(null, null, inactiveRoom, null),
                preferences(null, null, UUID.randomUUID(), null))) {
            assertThat(put(PATH, DENTIST, body)).as(body).hasStatus(HttpStatus.CONFLICT);
        }
        assertThat(get(PATH, DENTIST)).bodyJson().extractingPath("$.version").isNull();
    }

    /** Kept, and counting again if reactivated, but ignored meanwhile, without an error. */
    @Test
    void aPractitionerOrRoomDeactivatedLaterIsIgnored() throws SQLException {
        UUID own = insertPractitioner(CLINIC_A, DENTIST, true);
        UUID chosen = insertPractitioner(CLINIC_A, null, true);
        UUID room = insertRoom(CLINIC_A, true);
        put(PATH, DENTIST, preferences("WEEK", chosen, room, null));

        setStatus("practitioner_role", chosen, "INACTIVE");
        setStatus("location", room, "INACTIVE");

        MvcTestResult preferences = get(PATH, DENTIST);
        assertThat(preferences).hasStatusOk();
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.chosen.defaultPractitionerId")
                .isEqualTo(chosen.toString());
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.chosen.defaultLocationId")
                .isEqualTo(room.toString());
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.effective.defaultPractitionerId")
                .isEqualTo(own.toString());
        assertThat(preferences)
                .bodyJson()
                .extractingPath("$.effective.defaultLocationId")
                .isNull();
        // Saving again with the stale choice kept is refused, as for any inactive one.
        assertThat(put(PATH, DENTIST, preferences("DAY", chosen, null, 0L))).hasStatus(HttpStatus.CONFLICT);
    }

    /** Not even the clinic's administrator sees or overwrites another member's preferences. */
    @Test
    void eachMemberOnlyReachesTheirOwn() {
        put(PATH, DENTIST, preferences("WEEK", null, null, null));

        assertThat(get(PATH, ADMIN))
                .bodyJson()
                .extractingPath("$.chosen.agendaView")
                .isNull();
        assertThat(put(PATH, ADMIN, preferences("DAY", null, null, null))).hasStatusOk();

        assertThat(get(PATH, DENTIST))
                .bodyJson()
                .extractingPath("$.chosen.agendaView")
                .isEqualTo("WEEK");
        assertThat(get(PATH, ADMIN))
                .bodyJson()
                .extractingPath("$.chosen.agendaView")
                .isEqualTo("DAY");
    }

    @Test
    void theLanguageIsTheUsersInEveryClinic() {
        assertThat(get("/api/v1/me", DENTIST))
                .bodyJson()
                .extractingPath("$.language")
                .isNull();

        assertThat(put(LANGUAGE_PATH, DENTIST, "{\"language\":\"ES\"}")).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(get("/api/v1/me", DENTIST))
                .bodyJson()
                .extractingPath("$.language")
                .isEqualTo("ES");
        assertThat(get(PATH, DENTIST))
                .bodyJson()
                .extractingPath("$.effective.language")
                .isEqualTo("ES");
        assertThat(get("/api/v1/me", ADMIN))
                .bodyJson()
                .extractingPath("$.language")
                .isNull();

        assertThat(put(LANGUAGE_PATH, DENTIST, "{\"language\":null}")).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(get("/api/v1/me", DENTIST))
                .bodyJson()
                .extractingPath("$.language")
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"language\":\"EN\"}",
                "{\"language\":\"es\"}",
                "{\"language\":\"\"}",
                "{\"language\":\"0\"}",
                "{\"language\":0}"
            })
    void theLanguageIsAClosedList(String body) {
        assertThat(put(LANGUAGE_PATH, DENTIST, body)).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(get("/api/v1/me", DENTIST))
                .bodyJson()
                .extractingPath("$.language")
                .isNull();
    }

    /** M00-T29: for that person in that clinic, and found again from another session. */
    @Test
    void anAdministratorHidesTheSetupListAndShowsItAgain() throws SQLException {
        UUID otherAdmin = RECEPTIONIST;
        IdentityTestDatabase.setRoles(CLINIC_A, otherAdmin, Set.of(ClinicRole.ADMIN_CLINICA));
        IdentityTestDatabase.insertMembership(CLINIC_B, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        assertSetupHidden(get(PATH, ADMIN), false);

        assertSetupHidden(put(SETUP_PATH, ADMIN, "{\"hidden\":true}"), true);
        // Twice is the same as once.
        assertSetupHidden(put(SETUP_PATH, ADMIN, "{\"hidden\":true}"), true);

        assertSetupHidden(get(PATH, ADMIN), true);
        assertSetupHidden(getIn(CLINIC_B, PATH, ADMIN), false);
        assertSetupHidden(get(PATH, otherAdmin), false);

        assertSetupHidden(put(SETUP_PATH, ADMIN, "{\"hidden\":false}"), false);
        assertSetupHidden(get(PATH, ADMIN), false);
    }

    /** Neither changes what the other one saved. */
    @Test
    void theSetupListAndTheOtherPreferencesAreSavedApart() {
        put(PATH, ADMIN, preferences("WEEK", null, null, null));
        put(SETUP_PATH, ADMIN, "{\"hidden\":true}");
        assertThat(get(PATH, ADMIN))
                .bodyJson()
                .extractingPath("$.chosen.agendaView")
                .isEqualTo("WEEK");

        MvcTestResult saved = put(PATH, ADMIN, preferences("DAY", null, null, 1L));

        assertSetupHidden(saved, true);
        assertThat(saved).bodyJson().extractingPath("$.chosen.agendaView").isEqualTo("DAY");
    }

    @ParameterizedTest
    @EnumSource(value = ClinicRole.class, mode = EnumSource.Mode.EXCLUDE, names = "ADMIN_CLINICA")
    void onlyAnAdministratorHidesTheSetupList(ClinicRole role) {
        assertForbidden(put(SETUP_PATH, userWith(role), "{\"hidden\":true}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"hidden\":null}", "{\"hidden\":\"maybe\"}"})
    void hidingTheSetupListNeedsAValue(String body) {
        assertThat(put(SETUP_PATH, ADMIN, body)).hasStatus(HttpStatus.BAD_REQUEST);
    }

    // --- Helpers ---

    private static void assertSetupHidden(MvcTestResult preferences, boolean hidden) {
        assertThat(preferences).hasStatusOk();
        assertThat(preferences).bodyJson().extractingPath("$.setupHidden").isEqualTo(hidden);
    }

    private static UUID userWith(ClinicRole role) {
        return switch (role) {
            case ADMIN_CLINICA -> ADMIN;
            case ODONTOLOGO -> DENTIST;
            case HIGIENISTA -> HYGIENIST;
            case RECEPCION -> RECEPTIONIST;
            case FACTURACION -> BILLING;
        };
    }

    private static String preferences(
            @Nullable String view, @Nullable UUID practitioner, @Nullable UUID room, @Nullable Long version) {
        return "{\"agendaView\":" + quoted(view) + ",\"defaultPractitionerId\":" + quoted(practitioner)
                + ",\"defaultLocationId\":" + quoted(room) + ",\"version\":" + version + "}";
    }

    private static String quoted(@Nullable Object value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    /** A practitioner record of {@code clinic}, inserted as the owner; {@code user} must be a member there. */
    private static UUID insertPractitioner(UUID clinic, @Nullable UUID user, boolean active) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = asOwnerIn(clinic);
                PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO practitioner_role (id, tenant_id, user_id, display_name, specialty, agenda_color,"
                                + " status, created_at, updated_at)"
                                + " VALUES (?, ?, ?, 'Dra. Pruebas', 'DENTAL_HYGIENE', '#1E88E5', ?, now(), now())")) {
            statement.setObject(1, id);
            statement.setObject(2, clinic);
            statement.setObject(3, user);
            statement.setString(4, active ? "ACTIVE" : "INACTIVE");
            statement.executeUpdate();
        }
        return id;
    }

    /** The clinic's settings, which the platform creates with it. */
    private static void insertSettings(UUID clinic) throws SQLException {
        try (Connection connection = asOwnerIn(clinic);
                PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO clinic_settings (id, tenant_id, created_at, updated_at)"
                                + " VALUES (?, ?, now(), now())")) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, clinic);
            statement.executeUpdate();
        }
    }

    private static void setClinicView(UUID clinic, String view) throws SQLException {
        try (Connection connection = asOwnerIn(clinic);
                PreparedStatement statement =
                        connection.prepareStatement("UPDATE clinic_settings SET default_agenda_view = ?")) {
            statement.setString(1, view);
            assertThat(statement.executeUpdate()).isOne();
        }
    }

    private static UUID insertRoom(UUID clinic, boolean active) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = asOwnerIn(clinic);
                PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO location (id, tenant_id, name, status, created_at, updated_at)"
                                + " VALUES (?, ?, ?, ?, now(), now())")) {
            statement.setObject(1, id);
            statement.setObject(2, clinic);
            statement.setString(3, "Gabinete " + id);
            statement.setString(4, active ? "ACTIVE" : "INACTIVE");
            statement.executeUpdate();
        }
        return id;
    }

    /** Changes the status of a record of clinic A as the owner, as its administrator would deactivate it. */
    private static void setStatus(String table, UUID id, String status) throws SQLException {
        String sql = switch (table) {
            case "practitioner_role" -> "UPDATE practitioner_role SET status = ? WHERE id = ?";
            case "location" -> "UPDATE location SET status = ? WHERE id = ?";
            default -> throw new IllegalArgumentException(table);
        };
        try (Connection connection = asOwnerIn(CLINIC_A);
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, status);
            statement.setObject(2, id);
            assertThat(statement.executeUpdate()).isOne();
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
        return getIn(CLINIC_A, path, user);
    }

    private MvcTestResult getIn(UUID clinic, String path, UUID user) {
        return mvc.get()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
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
