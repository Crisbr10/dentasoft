package app.dentasoft.scheduling.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import app.dentasoft.TestPostgresConfiguration;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;

/**
 * V034 keeps the cancellations that were stored without where they came from as they were, and asks every new one for it
 * (M04-T10, ADR 0043). Runs the migrations on a database of its own, up to V033, fills it, then applies V034.
 */
class CancellationOriginMigrationTests {

    private static final String DATABASE = "dentasoft_v034_test";
    private static final UUID CLINIC = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000034a0");
    private static final UUID PATIENT = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000034a1");
    private static final UUID PRACTITIONER = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000034a2");
    private static final UUID APPOINTMENT = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000034a3");

    private String url;

    @BeforeEach
    void migrateUpToV033() throws SQLException {
        TestPostgresConfiguration.dropDatabase(DATABASE);
        url = TestPostgresConfiguration.createDatabaseLikeDentasoft(DATABASE);
        flyway("33").migrate();
        try (Connection connection = owner()) {
            update(
                    connection,
                    "INSERT INTO clinic (id, name, legal_name, tax_id, created_at, updated_at)"
                            + " VALUES (?, 'Clínica Migración', 'Clínica Migración S.L.', 'B00000000', now(), now())",
                    CLINIC);
            update(
                    connection,
                    "INSERT INTO patient (id, tenant_id, record_number, given_name, family_name, name_search,"
                            + " created_at, updated_at)"
                            + " VALUES (?, ?, 1, 'Paciente', 'Prueba', 'paciente prueba', now(), now())",
                    PATIENT,
                    CLINIC);
            update(
                    connection,
                    "INSERT INTO practitioner_role (id, tenant_id, display_name, specialty, agenda_color, created_at,"
                            + " updated_at) VALUES (?, ?, 'Dra. Pruebas', 'DENTAL_HYGIENE', '#1E88E5', now(), now())",
                    PRACTITIONER,
                    CLINIC);
            update(
                    connection,
                    "INSERT INTO appointment (id, tenant_id, patient_id, practitioner_role_id, starts_at, ends_at,"
                            + " status, visit_type, created_at, updated_at) VALUES (?, ?, ?, ?,"
                            + " '2030-03-04T10:00:00Z', '2030-03-04T11:00:00Z', 'CANCELLED', 'CHECK_UP', now(), now())",
                    APPOINTMENT,
                    CLINIC,
                    PATIENT,
                    PRACTITIONER);
            update(
                    connection,
                    "INSERT INTO appointment_status_history (id, tenant_id, appointment_id, from_status, to_status,"
                            + " created_at, updated_at) VALUES (gen_random_uuid(), ?, ?, 'SCHEDULED', 'CANCELLED',"
                            + " '2026-12-01T10:00:00Z', '2026-12-01T10:00:00Z')",
                    CLINIC,
                    APPOINTMENT);
        }
    }

    @AfterEach
    void dropDatabase() throws SQLException {
        TestPostgresConfiguration.dropDatabase(DATABASE);
    }

    @Test
    void anOldCancellationStaysAsItWasAndANewOneSaysWhereItCameFrom() throws SQLException {
        List<String> before = rows("SELECT (to_jsonb(h))::text FROM appointment_status_history h");

        flyway("34").migrate();

        // Nothing of it changed, and its origin is not made up.
        assertThat(rows("SELECT (to_jsonb(h) - 'cancellation_origin')::text FROM appointment_status_history h"))
                .isEqualTo(before);
        assertThat(rows("SELECT count(*)::text FROM appointment_status_history WHERE cancellation_origin IS NULL"))
                .containsExactly("1");
        // Checked for the new rows only.
        assertThat(rows("SELECT convalidated::text FROM pg_constraint"
                        + " WHERE conname = 'appointment_status_history_origin_required_check'"))
                .containsExactly("false");
        assertRefused("appointment_status_history_origin_required_check", "CANCELLED", null);
        assertRefused("appointment_status_history_cancellation_origin_check", "CANCELLED", "DECEASED");
        assertRefused("appointment_status_history_origin_only_cancelled_check", "CONFIRMED", "AGENDA");
        add("CANCELLED", "AGENDA");
        add("CANCELLED", "PATIENT_DEACTIVATION");
        add("CONFIRMED", null);
        assertThat(rows("SELECT (relrowsecurity AND relforcerowsecurity)::text FROM pg_class"
                        + " WHERE oid = 'appointment_status_history'::regclass"))
                .containsExactly("true");
        assertThat(rows("SELECT has_any_column_privilege('dentasoft_app', 'appointment_status_history', 'UPDATE')::text"
                        + " || has_table_privilege('dentasoft_app', 'appointment_status_history', 'DELETE')::text"
                        + " || has_table_privilege('dentasoft_app', 'appointment_status_history', 'INSERT')::text"))
                .containsExactly("falsefalsetrue");
    }

    private void assertRefused(String constraint, String to, @Nullable String origin) {
        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> add(to, origin))
                .satisfies(error -> assertThat(error.getServerErrorMessage().getConstraint())
                        .isEqualTo(constraint));
    }

    private void add(String to, @Nullable String origin) throws SQLException {
        try (Connection connection = owner()) {
            update(
                    connection,
                    "INSERT INTO appointment_status_history (id, tenant_id, appointment_id, from_status, to_status,"
                            + " cancellation_origin, created_at, updated_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, 'SCHEDULED', ?, ?, now(), now())",
                    CLINIC,
                    APPOINTMENT,
                    to,
                    origin);
        }
    }

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(url, TestPostgresConfiguration.OWNER_USER, TestPostgresConfiguration.ownerPassword())
                .locations("classpath:db/migration")
                .target(target)
                .cleanDisabled(true)
                .load();
    }

    /** The owner, in the clinic: Row Level Security applies to it too. */
    private Connection owner() throws SQLException {
        Connection connection = TestPostgresConfiguration.connectAsOwner(url);
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
            statement.setString(1, CLINIC.toString());
            statement.execute();
        }
        return connection;
    }

    private List<String> rows(String sql) throws SQLException {
        try (Connection connection = owner();
                PreparedStatement statement = connection.prepareStatement(sql);
                ResultSet result = statement.executeQuery()) {
            List<String> rows = new ArrayList<>();
            while (result.next()) {
                rows.add(result.getString(1));
            }
            return rows;
        }
    }

    private static void update(Connection connection, String sql, @Nullable Object... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            statement.executeUpdate();
        }
    }
}
