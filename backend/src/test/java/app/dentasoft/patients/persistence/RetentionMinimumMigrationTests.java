package app.dentasoft.patients.persistence;

import static org.assertj.core.api.Assertions.assertThat;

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

/**
 * V030 raises to 15 the retention period of every clinic that stored fewer years, records each change in audit_log by
 * the system, and leaves alone the clinics with 15 or more, or with none (the platform's minimum). Runs the migrations
 * on a database of its own, up to V029, fills it, then applies V030 (ADR 0039).
 */
class RetentionMinimumMigrationTests {

    private static final String DATABASE = "dentasoft_v030_test";
    private static final UUID CLINIC_FIVE = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000030a0");
    private static final UUID CLINIC_TEN = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000030b0");
    private static final UUID CLINIC_FIFTEEN = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000030c0");
    private static final UUID CLINIC_TWENTY = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000030d0");
    private static final UUID CLINIC_NONE = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000030e0");

    private String url;

    @BeforeEach
    void migrateUpToV029() throws SQLException {
        TestPostgresConfiguration.dropDatabase(DATABASE);
        url = TestPostgresConfiguration.createDatabaseLikeDentasoft(DATABASE);
        flyway("29").migrate();
    }

    @AfterEach
    void dropDatabase() throws SQLException {
        TestPostgresConfiguration.dropDatabase(DATABASE);
    }

    @Test
    void raisesEveryPeriodBelowFifteenAndRecordsIt() throws SQLException {
        insertClinic(CLINIC_FIVE, 5);
        insertClinic(CLINIC_TEN, 10);
        insertClinic(CLINIC_FIFTEEN, 15);
        insertClinic(CLINIC_TWENTY, 20);
        insertClinic(CLINIC_NONE, null);

        flyway("30").migrate();

        assertThat(settings(CLINIC_FIVE)).containsExactly("15", "1");
        assertThat(settings(CLINIC_TEN)).containsExactly("15", "1");
        assertThat(settings(CLINIC_FIFTEEN)).containsExactly("15", "0");
        assertThat(settings(CLINIC_TWENTY)).containsExactly("20", "0");
        assertThat(settings(CLINIC_NONE)).containsExactly(null, "0");

        assertThat(audit(CLINIC_FIVE))
                .containsExactly(
                        "SYSTEM UPDATE CLINIC_SETTINGS {\"after\": 15, \"before\": 5, \"subtype\": \"CLINIC_RETENTION_CHANGED\"}");
        assertThat(audit(CLINIC_TEN))
                .containsExactly(
                        "SYSTEM UPDATE CLINIC_SETTINGS {\"after\": 15, \"before\": 10, \"subtype\": \"CLINIC_RETENTION_CHANGED\"}");
        assertThat(audit(CLINIC_FIFTEEN)).isEmpty();
        assertThat(audit(CLINIC_TWENTY)).isEmpty();
        assertThat(audit(CLINIC_NONE)).isEmpty();
        assertThat(forcesRowLevelSecurity()).isTrue();
    }

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(url, TestPostgresConfiguration.OWNER_USER, TestPostgresConfiguration.ownerPassword())
                .locations("classpath:db/migration")
                .target(target)
                .cleanDisabled(true)
                .load();
    }

    private void insertClinic(UUID clinic, @Nullable Integer retentionYears) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner(url)) {
            set(connection, "app.tenant_id", clinic);
            update(
                    connection,
                    "INSERT INTO clinic (id, name, legal_name, tax_id, created_at, updated_at)"
                            + " VALUES (?, 'Clínica Migración', 'Clínica Migración S.L.', 'B00000000', now(), now())",
                    clinic);
            update(
                    connection,
                    "INSERT INTO clinic_settings (id, tenant_id, retention_years, created_at, updated_at)"
                            + " VALUES (?, ?, ?, now(), now())",
                    UUID.randomUUID(),
                    clinic,
                    retentionYears);
        }
    }

    /** The clinic's period and the version of its settings. */
    private List<@Nullable String> settings(UUID clinic) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner(url)) {
            set(connection, "app.tenant_id", clinic);
            try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT retention_years::text, version::text FROM clinic_settings");
                    ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                List<@Nullable String> row = new ArrayList<>();
                row.add(result.getString(1));
                row.add(result.getString(2));
                return row;
            }
        }
    }

    private List<String> audit(UUID clinic) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner(url)) {
            set(connection, "app.tenant_id", clinic);
            try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT actor_type || ' ' || action || ' ' || entity_type || ' ' || details::text"
                                    + " FROM audit_log WHERE actor_id IS NULL ORDER BY occurred_at");
                    ResultSet result = statement.executeQuery()) {
                List<String> rows = new ArrayList<>();
                while (result.next()) {
                    rows.add(result.getString(1));
                }
                return rows;
            }
        }
    }

    private boolean forcesRowLevelSecurity() throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner(url);
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT relforcerowsecurity FROM pg_class WHERE oid = 'clinic'::regclass");
                ResultSet result = statement.executeQuery()) {
            assertThat(result.next()).isTrue();
            return result.getBoolean(1);
        }
    }

    private static void set(Connection connection, String setting, UUID value) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config(?, ?, false)")) {
            statement.setString(1, setting);
            statement.setString(2, value.toString());
            statement.execute();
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
