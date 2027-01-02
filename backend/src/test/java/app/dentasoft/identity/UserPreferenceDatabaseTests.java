package app.dentasoft.identity;

import static app.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static app.dentasoft.TestPostgresConfiguration.connectAsOwner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.identity.persistence.UserClinicPreference;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What PostgreSQL itself guarantees about personal preferences (V015), through SQL on the application's role, which
 * Hibernate does not filter: each user only reads, creates and changes their own preferences, also against an
 * administrator of the same clinic; the practitioner and room are the same clinic's; nothing is deleted; and the
 * values are the closed lists the application knows.
 */
@IntegrationTest
class UserPreferenceDatabaseTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN_A = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000010a1");
    private static final UUID DENTIST_A = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000010a2");
    private static final UUID DENTIST_B = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000010b1");
    private static final List<UUID> USERS = List.of(ADMIN_A, DENTIST_A, DENTIST_B);

    private static final String INSUFFICIENT_PRIVILEGE = "42501";
    private static final String FOREIGN_KEY_VIOLATION = "23503";
    private static final String CHECK_VIOLATION = "23514";

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        for (UUID user : USERS) {
            IdentityTestDatabase.insertUser(user);
        }
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN_A, ClinicRole.ADMIN_CLINICA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, DENTIST_A, ClinicRole.ODONTOLOGO, true);
        IdentityTestDatabase.insertMembership(CLINIC_B, DENTIST_B, ClinicRole.ODONTOLOGO, true);
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(
                List.of("user_clinic_preference", "practitioner_role", "location", "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @Test
    void aUserReadsAndChangesTheirOwnPreferences() throws SQLException {
        insertPreference(CLINIC_A, DENTIST_A, "DAY");

        assertThat(count(CLINIC_A, DENTIST_A)).isOne();
        assertThat(update(CLINIC_A, DENTIST_A, "UPDATE user_clinic_preference SET agenda_view = 'WEEK'"))
                .isOne();
        assertThat(storedView(CLINIC_A, DENTIST_A)).isEqualTo("WEEK");
    }

    /** tenant_isolation alone would let the administrator through: the restrictive policy keeps them out. */
    @Test
    void notEvenTheClinicsAdministratorReadsOrChangesAnotherUsersPreferences() throws SQLException {
        insertPreference(CLINIC_A, DENTIST_A, "DAY");

        assertThat(count(CLINIC_A, ADMIN_A)).isZero();
        assertThat(update(CLINIC_A, ADMIN_A, "UPDATE user_clinic_preference SET agenda_view = 'WEEK'"))
                .isZero();
        assertThat(storedView(CLINIC_A, DENTIST_A)).isEqualTo("DAY");
    }

    @Test
    void nobodyCreatesPreferencesForAnotherUser() {
        assertRejected(INSUFFICIENT_PRIVILEGE, () -> insertPreference(CLINIC_A, ADMIN_A, DENTIST_A, "DAY"));
    }

    /** A process without a user (a job, a listener) sees no one's preferences. */
    @Test
    void withoutAUserNoPreferenceIsVisible() throws SQLException {
        insertPreference(CLINIC_A, DENTIST_A, "DAY");

        assertThat(count(CLINIC_A, null)).isZero();
    }

    @Test
    void preferencesNeverChangeUserAndAreNeverDeleted() throws SQLException {
        insertPreference(CLINIC_A, DENTIST_A, "DAY");

        assertRejected(
                INSUFFICIENT_PRIVILEGE,
                () -> update(CLINIC_A, DENTIST_A, "UPDATE user_clinic_preference SET user_id = '" + ADMIN_A + "'"));
        assertRejected(INSUFFICIENT_PRIVILEGE, () -> update(CLINIC_A, DENTIST_A, "DELETE FROM user_clinic_preference"));
        assertRejected(
                INSUFFICIENT_PRIVILEGE,
                () -> update(CLINIC_A, DENTIST_A, "UPDATE user_clinic_preference SET created_at = now()"));
    }

    /** Someone who is not a member of the clinic, or only of another one, has no preferences there. */
    @Test
    void onlyAMemberOfTheClinicHasPreferencesThere() {
        assertRejected(FOREIGN_KEY_VIOLATION, () -> insertPreference(CLINIC_A, DENTIST_B, "DAY"));
    }

    @Test
    void theDefaultPractitionerAndRoomAreTheSameClinics() throws SQLException {
        insertPreference(CLINIC_A, DENTIST_A, null);
        UUID ownPractitioner = insertPractitioner(CLINIC_A);
        UUID ownRoom = insertRoom(CLINIC_A);
        UUID otherPractitioner = insertPractitioner(CLINIC_B);
        UUID otherRoom = insertRoom(CLINIC_B);

        assertThat(update(
                        CLINIC_A,
                        DENTIST_A,
                        "UPDATE user_clinic_preference SET default_practitioner_id = '" + ownPractitioner
                                + "', default_location_id = '" + ownRoom + "'"))
                .isOne();
        assertRejected(
                FOREIGN_KEY_VIOLATION,
                () -> update(
                        CLINIC_A,
                        DENTIST_A,
                        "UPDATE user_clinic_preference SET default_practitioner_id = '" + otherPractitioner + "'"));
        assertRejected(
                FOREIGN_KEY_VIOLATION,
                () -> update(
                        CLINIC_A,
                        DENTIST_A,
                        "UPDATE user_clinic_preference SET default_location_id = '" + otherRoom + "'"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONTH", "day", ""})
    void theAgendaViewIsOneOfTheKnownViews(String view) throws SQLException {
        insertPreference(CLINIC_A, DENTIST_A, null);

        assertRejected(
                CHECK_VIOLATION,
                () -> update(CLINIC_A, DENTIST_A, "UPDATE user_clinic_preference SET agenda_view = '" + view + "'"));
    }

    /** The three views of the agenda (V033, M06-T05). */
    @ParameterizedTest
    @ValueSource(strings = {"DAY", "DAY_ROOM", "WEEK"})
    void everyViewOfTheAgendaIsStored(String view) throws SQLException {
        insertPreference(CLINIC_A, DENTIST_A, null);

        assertThat(update(CLINIC_A, DENTIST_A, "UPDATE user_clinic_preference SET agenda_view = '" + view + "'"))
                .isOne();
        assertThat(storedView(CLINIC_A, DENTIST_A)).isEqualTo(view);
    }

    @Test
    void aUserChoosesWhatTheColoursOfTheAgendaFollow() throws SQLException {
        insertPreference(CLINIC_A, DENTIST_A, null);

        for (String colour : List.of("'PRACTITIONER'", "'STATUS'", "NULL")) {
            assertThat(update(CLINIC_A, DENTIST_A, "UPDATE user_clinic_preference SET agenda_color_by = " + colour))
                    .isOne();
        }
        assertThat(update(CLINIC_A, ADMIN_A, "UPDATE user_clinic_preference SET agenda_color_by = 'STATUS'"))
                .isZero();
        for (String unknown : List.of("ROOM", "status", "")) {
            assertRejected(
                    CHECK_VIOLATION,
                    () -> update(
                            CLINIC_A,
                            DENTIST_A,
                            "UPDATE user_clinic_preference SET agenda_color_by = '" + unknown + "'"));
        }
    }

    /** V035: the column is granted, in sight by default, and as personal as the rest of the row. */
    @Test
    void aUserHidesTheSetupListOnlyForThemselves() throws SQLException {
        insertPreference(CLINIC_A, DENTIST_A, null);

        assertThat(update(
                        CLINIC_A,
                        DENTIST_A,
                        "UPDATE user_clinic_preference SET setup_hidden = true WHERE NOT setup_hidden"))
                .isOne();
        assertThat(update(CLINIC_A, ADMIN_A, "UPDATE user_clinic_preference SET setup_hidden = false"))
                .isZero();
    }

    @Test
    void aUserChangesTheirLanguageAndNothingElseOfTheirAccount() throws SQLException {
        assertThat(update(null, DENTIST_A, "UPDATE user_account SET language = 'ES'"))
                .isOne();

        assertRejected(CHECK_VIOLATION, () -> update(null, DENTIST_A, "UPDATE user_account SET language = 'EN'"));
        assertRejected(CHECK_VIOLATION, () -> update(null, DENTIST_A, "UPDATE user_account SET language = 'es'"));
        assertRejected(
                INSUFFICIENT_PRIVILEGE, () -> update(null, DENTIST_A, "UPDATE user_account SET status = 'DISABLED'"));
        // Row Level Security of V007: another user's account is not even found.
        assertThat(update(null, ADMIN_A, "UPDATE user_account SET language = 'ES' WHERE id = '" + DENTIST_B + "'"))
                .isZero();
    }

    /** The service tells a race for the user's row by the name of the unique key PostgreSQL reports. */
    @Test
    void theUniqueKeyTheServiceRecognisesExists() throws SQLException {
        try (Connection connection = connectAsOwner();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT count(*) FROM pg_class WHERE relkind = 'i' AND relname = ?")) {
            statement.setString(1, UserClinicPreference.USER_KEY);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                assertThat(result.getInt(1)).isOne();
            }
        }
    }

    // --- Helpers ---

    private static void insertPreference(UUID clinic, UUID user, @Nullable String view) throws SQLException {
        insertPreference(clinic, user, user, view);
    }

    /** Inserts, as the application signed in as {@code signedIn}, a row of preferences of {@code owner}. */
    private static void insertPreference(UUID clinic, UUID signedIn, UUID owner, @Nullable String view)
            throws SQLException {
        try (Connection connection = asApplication(clinic, signedIn);
                PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO user_clinic_preference (id, tenant_id, user_id, agenda_view, created_at, updated_at)"
                                + " VALUES (?, ?, ?, ?, now(), now())")) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, clinic);
            statement.setObject(3, owner);
            statement.setString(4, view);
            statement.executeUpdate();
            connection.commit();
        }
    }

    private static int update(@Nullable UUID clinic, @Nullable UUID user, String sql) throws SQLException {
        try (Connection connection = asApplication(clinic, user);
                var statement = connection.createStatement()) {
            int rows = statement.executeUpdate(sql);
            connection.commit();
            return rows;
        }
    }

    private static int count(UUID clinic, @Nullable UUID user) throws SQLException {
        try (Connection connection = asApplication(clinic, user);
                var statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT count(*) FROM user_clinic_preference")) {
            result.next();
            return result.getInt(1);
        }
    }

    /** The stored view of {@code user} in {@code clinic}, read as the owner, whom the restrictive policy does not limit. */
    private static @Nullable String storedView(UUID clinic, UUID user) throws SQLException {
        try (Connection connection = connectAsOwner()) {
            setSession(connection, "app.tenant_id", clinic);
            try (PreparedStatement statement =
                    connection.prepareStatement("SELECT agenda_view FROM user_clinic_preference WHERE user_id = ?")) {
                statement.setObject(1, user);
                try (ResultSet result = statement.executeQuery()) {
                    result.next();
                    return result.getString(1);
                }
            }
        }
    }

    private static UUID insertPractitioner(UUID clinic) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = connectAsOwner()) {
            setSession(connection, "app.tenant_id", clinic);
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO practitioner_role (id, tenant_id, display_name, specialty, agenda_color, created_at,"
                            + " updated_at) VALUES (?, ?, 'Dra. Pruebas', 'DENTAL_HYGIENE', '#1E88E5', now(), now())")) {
                statement.setObject(1, id);
                statement.setObject(2, clinic);
                statement.executeUpdate();
            }
        }
        return id;
    }

    private static UUID insertRoom(UUID clinic) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = connectAsOwner()) {
            setSession(connection, "app.tenant_id", clinic);
            try (PreparedStatement statement =
                    connection.prepareStatement("INSERT INTO location (id, tenant_id, name, created_at, updated_at)"
                            + " VALUES (?, ?, ?, now(), now())")) {
                statement.setObject(1, id);
                statement.setObject(2, clinic);
                statement.setString(3, "Gabinete " + id);
                statement.executeUpdate();
            }
        }
        return id;
    }

    /** A transaction of the application, as it opens one: the clinic and the user, when given, for that transaction. */
    private static Connection asApplication(@Nullable UUID clinic, @Nullable UUID user) throws SQLException {
        Connection connection = connectAsApplication();
        connection.setAutoCommit(false);
        if (clinic != null) {
            setLocal(connection, "app.tenant_id", clinic);
        }
        if (user != null) {
            setLocal(connection, "app.user_id", user);
        }
        return connection;
    }

    private static void setLocal(Connection connection, String setting, UUID value) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config(?, ?, true)")) {
            statement.setString(1, setting);
            statement.setString(2, value.toString());
            statement.execute();
        }
    }

    private static void setSession(Connection connection, String setting, UUID value) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config(?, ?, false)")) {
            statement.setString(1, setting);
            statement.setString(2, value.toString());
            statement.execute();
        }
    }

    private static void assertRejected(String sqlState, SqlCall call) {
        assertThatExceptionOfType(SQLException.class)
                .isThrownBy(call::run)
                .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(sqlState));
    }

    @FunctionalInterface
    private interface SqlCall {
        void run() throws SQLException;
    }
}
