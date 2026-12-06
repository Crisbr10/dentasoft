package es.crisbr.dentasoft.identity;

import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.TestPostgresConfiguration;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * V018 turns {@code clinic_membership.role} into {@code roles} over existing data: every member, invitation and inactive
 * membership keeps exactly its one role, and nothing else in the row changes. Runs the migrations on a database of its
 * own, up to V017, fills it as the application did, then applies V018.
 */
class ClinicMembershipRolesMigrationTests {

    private static final String DATABASE = "dentasoft_v018_test";
    private static final UUID CLINIC_A = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000018a0");
    private static final UUID CLINIC_B = UUID.fromString("5f0c2b1e-0000-7000-8000-0000000018b0");

    private String url;

    @BeforeEach
    void migrateUpToV017() throws SQLException {
        TestPostgresConfiguration.dropDatabase(DATABASE);
        url = TestPostgresConfiguration.createDatabaseLikeDentasoft(DATABASE);
        flyway("17").migrate();
    }

    @AfterEach
    void dropDatabase() throws SQLException {
        TestPostgresConfiguration.dropDatabase(DATABASE);
    }

    @Test
    void everyMembershipKeepsExactlyItsRole() throws SQLException {
        List<Member> members = new ArrayList<>();
        int n = 0;
        for (UUID clinic : List.of(CLINIC_A, CLINIC_B)) {
            insertClinic(clinic);
            for (ClinicRole role : ClinicRole.values()) {
                for (String state : List.of("accepted", "pending", "inactive")) {
                    members.add(insertMembership(
                            clinic, new UUID(0x5f0c2b1e00004000L, 0x8000000000001800L + n++), role, state));
                }
            }
        }
        List<String> before = rowsWithoutRole(members);

        flyway("18").migrate();

        for (Member member : members) {
            assertThat(roles(member))
                    .as("%s", member)
                    .containsExactly(member.role().name());
        }
        assertThat(rowsWithoutRole(members)).isEqualTo(before);
    }

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(url, TestPostgresConfiguration.OWNER_USER, TestPostgresConfiguration.ownerPassword())
                .locations("classpath:db/migration")
                .target(target)
                .cleanDisabled(true)
                .load();
    }

    private void insertClinic(UUID clinic) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner(url)) {
            set(connection, "app.tenant_id", clinic);
            update(
                    connection,
                    "INSERT INTO clinic (id, name, legal_name, tax_id, created_at, updated_at)"
                            + " VALUES (?, 'Clínica Migración', 'Clínica Migración S.L.', 'B00000000', now(), now())",
                    clinic);
        }
    }

    private Member insertMembership(UUID clinic, UUID user, ClinicRole role, String state) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = TestPostgresConfiguration.connectAsOwner(url)) {
            set(connection, "app.user_id", user);
            update(
                    connection,
                    "INSERT INTO user_account (id, status, created_at, updated_at) VALUES (?, 'ACTIVE', now(), now())",
                    user);
            set(connection, "app.tenant_id", clinic);
            update(
                    connection,
                    "INSERT INTO clinic_membership (id, tenant_id, user_id, role, active, accepted_at, created_at,"
                            + " updated_at, version) VALUES (?, ?, ?, ?, ?, "
                            + ("pending".equals(state) ? "NULL" : "now() - interval '1 day'")
                            + ", now() - interval '2 days', now() - interval '1 hour', 3)",
                    id,
                    clinic,
                    user,
                    role.name(),
                    !"inactive".equals(state));
        }
        return new Member(id, clinic, role, state);
    }

    private List<String> roles(Member member) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner(url)) {
            set(connection, "app.tenant_id", member.clinic());
            try (PreparedStatement statement =
                    connection.prepareStatement("SELECT roles FROM clinic_membership WHERE id = ?")) {
                statement.setObject(1, member.id());
                try (ResultSet result = statement.executeQuery()) {
                    assertThat(result.next()).isTrue();
                    return List.of((String[]) result.getArray(1).getArray());
                }
            }
        }
    }

    /** Every column but the role, as JSON, for every member: equal only if V018 changed nothing else. */
    private List<String> rowsWithoutRole(List<Member> members) throws SQLException {
        List<String> rows = new ArrayList<>();
        for (Member member : members) {
            try (Connection connection = TestPostgresConfiguration.connectAsOwner(url)) {
                set(connection, "app.tenant_id", member.clinic());
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT (to_jsonb(m) - 'role' - 'roles')::text FROM clinic_membership m WHERE id = ?")) {
                    statement.setObject(1, member.id());
                    try (ResultSet result = statement.executeQuery()) {
                        assertThat(result.next()).isTrue();
                        rows.add(result.getString(1));
                    }
                }
            }
        }
        return rows;
    }

    private static void set(Connection connection, String setting, UUID value) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config(?, ?, false)")) {
            statement.setString(1, setting);
            statement.setString(2, value.toString());
            statement.execute();
        }
    }

    private static void update(Connection connection, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setObject(i + 1, values[i]);
            }
            statement.executeUpdate();
        }
    }

    private record Member(UUID id, UUID clinic, ClinicRole role, String state) {}
}
