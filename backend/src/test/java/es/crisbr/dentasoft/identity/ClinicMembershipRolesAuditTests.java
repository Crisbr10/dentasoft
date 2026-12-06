package es.crisbr.dentasoft.identity;

import static es.crisbr.dentasoft.TestPostgresConfiguration.APP_USER;
import static es.crisbr.dentasoft.TestPostgresConfiguration.OWNER_USER;
import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsOwner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.audit.AuditLogDatabase;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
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
import org.postgresql.util.PSQLException;

/**
 * The trigger {@code clinic_membership_roles_audit} (V018): a change of a membership's roles by the application is
 * recorded by the database, with both sets taken from the row, the user from {@code app.user_id} and the clinic from
 * the row; the application cannot write details itself ({@code AuditLogDatabaseTests}).
 */
@IntegrationTest
class ClinicMembershipRolesAuditTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID ADMIN = UUID.fromString("7a1d0c00-0000-4000-8000-0000000000d1");
    private static final UUID MEMBER = UUID.fromString("7a1d0c00-0000-4000-8000-0000000000d2");
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    private UUID membership;

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        IdentityTestDatabase.insertUser(ADMIN);
        IdentityTestDatabase.insertUser(MEMBER);
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        membership = IdentityTestDatabase.insertMembership(CLINIC_A, MEMBER, ClinicRole.RECEPCION, true);
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("clinic_membership"));
        IdentityTestDatabase.deleteUsers(List.of(ADMIN, MEMBER));
    }

    @Test
    void changingTheRolesLeavesOneEntryWithTheSetBeforeAndTheSetAfter() throws SQLException {
        asApplication(ADMIN, "UPDATE clinic_membership SET roles = '{ADMIN_CLINICA,ODONTOLOGO}' WHERE id = ?");

        assertThat(IdentityTestDatabase.membership(CLINIC_A, MEMBER)).contains("ADMIN_CLINICA,ODONTOLOGO/true");
        assertThat(AuditLogDatabase.entries(CLINIC_A, membership))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.tenantId()).isEqualTo(CLINIC_A);
                    assertThat(entry.actorType()).isEqualTo("USER");
                    assertThat(entry.actorId()).isEqualTo(ADMIN);
                    assertThat(entry.action()).isEqualTo("UPDATE");
                    assertThat(entry.entityType()).isEqualTo("CLINIC_MEMBERSHIP");
                    assertThat(entry.outcome()).isEqualTo("SUCCESS");
                    assertThat(entry.details())
                            .isEqualTo("{\"after\": [\"ADMIN_CLINICA\", \"ODONTOLOGO\"], \"before\": [\"RECEPCION\"],"
                                    + " \"subtype\": \"CLINIC_MEMBERSHIP_ROLES_CHANGED\"}");
                });
    }

    /** Only a change of the roles: the same roles written again, or another column, leave no entry. */
    @Test
    void anUpdateThatKeepsTheRolesLeavesNoEntry() throws SQLException {
        asApplication(ADMIN, "UPDATE clinic_membership SET roles = '{RECEPCION}' WHERE id = ?");
        asApplication(ADMIN, "UPDATE clinic_membership SET roles = roles, version = version + 1 WHERE id = ?");
        asApplication(ADMIN, "UPDATE clinic_membership SET active = false WHERE id = ?");

        assertThat(IdentityTestDatabase.membership(CLINIC_A, MEMBER)).contains("RECEPCION/false");
        assertThat(AuditLogDatabase.entries(CLINIC_A, membership)).isEmpty();
    }

    /** A change nobody would answer for is refused rather than left unrecorded. */
    @Test
    void theApplicationCannotChangeRolesWithoutAUser() throws SQLException {
        assertThatThrownBy(
                        () -> asApplication(null, "UPDATE clinic_membership SET roles = '{ODONTOLOGO}' WHERE id = ?"))
                .isInstanceOfSatisfying(
                        PSQLException.class,
                        rejected -> assertThat(rejected.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));

        assertThat(IdentityTestDatabase.membership(CLINIC_A, MEMBER)).contains("RECEPCION/true");
        assertThat(AuditLogDatabase.entries(CLINIC_A, membership)).isEmpty();
    }

    /**
     * It writes as the owner, with a search path nobody can change, and nobody may call it: only the trigger runs it,
     * and a trigger needs no EXECUTE from whoever fires it.
     */
    @Test
    void runsAsTheOwnerWithAFixedSearchPathAndNobodyMayCallIt() throws SQLException {
        try (Connection connection = connectAsOwner();
                PreparedStatement statement = connection.prepareStatement("SELECT p.prosecdef,"
                        + " pg_get_userbyid(p.proowner), array_to_string(p.proconfig, ';'),"
                        + " has_function_privilege('public', p.oid, 'EXECUTE'),"
                        + " has_function_privilege(?, p.oid, 'EXECUTE'),"
                        + " has_function_privilege('dentasoft_platform', p.oid, 'EXECUTE')"
                        + " FROM pg_proc p WHERE p.oid = 'audit_clinic_membership_roles()'::regprocedure");
                ResultSet row = executeWith(statement, APP_USER)) {
            assertThat(row.next()).isTrue();
            assertThat(row.getBoolean(1)).as("SECURITY DEFINER").isTrue();
            assertThat(row.getString(2)).isEqualTo(OWNER_USER);
            assertThat(row.getString(3)).isEqualTo("search_path=pg_catalog, pg_temp");
            assertThat(row.getBoolean(4)).as("PUBLIC").isFalse();
            assertThat(row.getBoolean(5)).as("application").isFalse();
            assertThat(row.getBoolean(6)).as("platform").isFalse();
        }
    }

    private static ResultSet executeWith(PreparedStatement statement, String role) throws SQLException {
        statement.setString(1, role);
        return statement.executeQuery();
    }

    /** Runs {@code sql} on the membership as the application, in the clinic, as {@code user} (none if null). */
    private void asApplication(@Nullable UUID user, String sql) throws SQLException {
        try (Connection connection = connectAsApplication()) {
            connection.setAutoCommit(false);
            setLocal(connection, "app.tenant_id", CLINIC_A.toString());
            if (user != null) {
                setLocal(connection, "app.user_id", user.toString());
            }
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, membership);
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
            connection.commit();
        }
    }

    private static void setLocal(Connection connection, String name, String value) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config(?, ?, true)")) {
            statement.setString(1, name);
            statement.setString(2, value);
            statement.execute();
        }
    }
}
