package app.dentasoft.tenancy;

import static app.dentasoft.TestPostgresConfiguration.APP_USER;
import static app.dentasoft.TestPostgresConfiguration.PLATFORM_USER;
import static app.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.tenancy.TenantIsolationInspector.AllowedPolicy;
import app.dentasoft.tenancy.TenantIsolationInspector.ApplicationInsertPolicy;
import app.dentasoft.tenancy.TenantIsolationInspector.ApplicationReadPolicy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Guard for the multi-clinic rule of AGENTS.md, run on the schema after all migrations: every table except Flyway's
 * history and the event publications ({@link #EVENT_PUBLICATIONS}) is isolated by clinic (see {@link TenantIsolationInspector}), or by user when it is listed in
 * {@link #USER_ISOLATED_TABLES}, and the application role cannot escape Row Level Security. A new table that skips
 * {@code enable_tenant_isolation}, or brings a policy of its own, fails here.
 */
@IntegrationTest
class RowLevelSecurityGuardTests {

    private static final String SCHEMA = "public";

    /**
     * Spring Modulith's registry (V029, ADR 0038): its library defines the columns, so it has no {@code tenant_id}. It
     * only keeps the identifiers of events that are under way or failed.
     */
    private static final String EVENT_PUBLICATIONS = "event_publication";

    /** {@code app.user_id} as PostgreSQL prints it in a policy expression. */
    private static final String CURRENT_USER = "(NULLIF(current_setting('app.user_id'::text, true), ''::text))::uuid";

    private static final String CURRENT_CLINIC =
            "(NULLIF(current_setting('app.tenant_id'::text, true), ''::text))::uuid";

    /** "No active clinic", as PostgreSQL prints it in a policy expression. */
    private static final String NO_CLINIC = "(NULLIF(current_setting('app.tenant_id'::text, true), ''::text) IS NULL)";

    /**
     * Tables whose policy compares a column other than {@code tenant_id}. Every entry needs a reason: {@code clinic} is
     * the tenant itself, so its rows are isolated by {@code id}.
     */
    private static final Map<String, String> TENANT_COLUMN_EXCEPTIONS = Map.of("clinic", "id");

    /** A membership that includes {@code ADMIN_CLINICA} (V018: roles is an array). */
    private static final String ADMIN_IN_ROLES = "('ADMIN_CLINICA'::text = ANY ((roles)::text[]))";

    /** The platform invites the first administrator, who may also be a dentist or hygienist, and nothing else (V018). */
    private static final String ROLES_THE_PLATFORM_GIVES = "(roles <@ ARRAY['ADMIN_CLINICA'::character varying,"
            + " 'ODONTOLOGO'::character varying, 'HIGIENISTA'::character varying])";

    /**
     * Policies allowed next to {@code tenant_isolation}. Every entry needs a reason: the platform administration
     * (ADR 0011, V002) lists, creates and changes the status of every clinic, and creates their initial settings, as
     * {@code dentasoft_platform} only. It also records what it does in {@code audit_log}, under the affected clinic,
     * but only as itself and only about that clinic, creating or changing it (V004). No DELETE policy, and none on any other table.
     *
     * <p>It also invites the first administrator of a clinic (V013, ADR 0018): it creates the person's account in its
     * own name, sees the {@code ADMIN_CLINICA} memberships, creates a pending one and cancels or reactivates it while
     * it is pending, and records it in {@code audit_log} under the membership's own clinic. Restrictive policies
     * keep it there even if {@code app.tenant_id} or {@code app.user_id} would let {@code tenant_isolation} or
     * {@code user_isolation} through: it works without an active clinic, and only creates invited accounts.
     */
    private static final Set<AllowedPolicy> ALLOWED_POLICIES = Set.of(
            new AllowedPolicy("clinic", "platform_select", PLATFORM_USER, "SELECT", "true", null),
            new AllowedPolicy("clinic", "platform_insert", PLATFORM_USER, "INSERT", null, "true"),
            new AllowedPolicy("clinic", "platform_update", PLATFORM_USER, "UPDATE", "true", "true"),
            new AllowedPolicy("clinic_settings", "platform_insert", PLATFORM_USER, "INSERT", null, "true"),
            new AllowedPolicy(
                    "audit_log",
                    "platform_insert",
                    PLATFORM_USER,
                    "INSERT",
                    null,
                    "((actor_type = 'PLATFORM'::text) AND (action = ANY (ARRAY['CREATE'::text, 'UPDATE'::text]))"
                            + " AND (((entity_type = 'CLINIC'::text) AND (entity_id = tenant_id))"
                            + " OR ((entity_type = 'CLINIC_MEMBERSHIP'::text) AND (EXISTS ( SELECT 1\n"
                            + "   FROM clinic_membership m\n"
                            + "  WHERE ((m.id = audit_log.entity_id) AND (m.tenant_id = audit_log.tenant_id)))))))"),
            new AllowedPolicy(
                    "user_account",
                    "platform_insert",
                    PLATFORM_USER,
                    "INSERT",
                    null,
                    "(((status)::text = 'ACTIVE'::text) AND (created_by = " + CURRENT_USER
                            + ") AND (updated_by = created_by))"),
            new AllowedPolicy(
                    "clinic_membership",
                    "platform_select",
                    PLATFORM_USER,
                    "SELECT",
                    "('ADMIN_CLINICA'::text = ANY ((roles)::text[]))",
                    null),
            new AllowedPolicy(
                    "clinic_membership",
                    "platform_insert",
                    PLATFORM_USER,
                    "INSERT",
                    null,
                    "(" + ADMIN_IN_ROLES + " AND " + ROLES_THE_PLATFORM_GIVES + " AND active AND (accepted_at IS NULL)"
                            + " AND (created_by = " + CURRENT_USER + ") AND (updated_by = created_by) AND (user_id <> "
                            + CURRENT_USER + "))"),
            new AllowedPolicy(
                    "clinic_membership",
                    "platform_update",
                    PLATFORM_USER,
                    "UPDATE",
                    "(" + ADMIN_IN_ROLES + " AND (accepted_at IS NULL))",
                    "(" + ADMIN_IN_ROLES + " AND " + ROLES_THE_PLATFORM_GIVES + " AND (accepted_at IS NULL)"
                            + " AND (updated_by = " + CURRENT_USER + ") AND (user_id <> " + CURRENT_USER + "))"),
            new AllowedPolicy(
                    "clinic_membership", "platform_without_clinic", PLATFORM_USER, "ALL", NO_CLINIC, NO_CLINIC, true),
            new AllowedPolicy(
                    "user_account", "platform_without_clinic", PLATFORM_USER, "ALL", NO_CLINIC, NO_CLINIC, true),
            new AllowedPolicy("audit_log", "platform_without_clinic", PLATFORM_USER, "ALL", NO_CLINIC, NO_CLINIC, true),
            // Each user only reaches their own preferences among the clinic's (V015, M02-T10): restrictive, so it
            // only narrows what tenant_isolation lets the application see.
            new AllowedPolicy(
                    "user_clinic_preference",
                    "own_preferences",
                    APP_USER,
                    "ALL",
                    "(user_id = " + CURRENT_USER + ")",
                    "(user_id = " + CURRENT_USER + ")",
                    true),
            new AllowedPolicy(
                    "user_account",
                    "platform_insert_check",
                    PLATFORM_USER,
                    "INSERT",
                    null,
                    "(((status)::text = 'ACTIVE'::text) AND (created_by = " + CURRENT_USER
                            + ") AND (updated_by = created_by))",
                    true));

    /**
     * Tables whose rows belong to a user instead of a clinic, isolated by {@code app.user_id} with
     * {@code enable_user_isolation} (V007, ADR 0015). Every entry needs a reason: {@code user_account} is the user
     * itself, in every clinic, so its rows are isolated by {@code id}, the Keycloak user ID.
     */
    private static final Map<String, String> USER_ISOLATED_TABLES = Map.of("user_account", "id");

    /**
     * {@code SELECT} policies of the application role allowed next to the isolation policy. Every entry needs a reason:
     * before there is an active clinic, a user reads their own memberships in every clinic ({@code GET /api/v1/me},
     * the check of the active clinic in M02-T04), and the clinics in which one of them is active (V007, ADR 0015).
     */
    private static final Set<ApplicationReadPolicy> APPLICATION_READ_POLICIES = Set.of(
            new ApplicationReadPolicy("clinic_membership", "own_memberships", "(user_id = " + CURRENT_USER + ")"),
            new ApplicationReadPolicy(
                    "clinic",
                    "member_select",
                    "(EXISTS ( SELECT 1\n   FROM clinic_membership m\n  WHERE ((m.tenant_id = clinic.id)"
                            + " AND (m.user_id = " + CURRENT_USER + ") AND m.active)))"));

    /**
     * {@code INSERT} policies of the application role allowed next to the isolation policy. Every entry needs a reason:
     * an administrator inviting someone creates that person's account, which {@code user_isolation} would refuse, but
     * only an active one, by an active administrator of the active clinic and in their name (V008, ADR 0016).
     */
    private static final Set<ApplicationInsertPolicy> APPLICATION_INSERT_POLICIES = Set.of(new ApplicationInsertPolicy(
            "user_account",
            "invited_insert",
            "(((status)::text = 'ACTIVE'::text) AND (created_by = " + CURRENT_USER + ") AND (updated_by = created_by)"
                    + " AND (EXISTS ( SELECT 1\n   FROM clinic_membership m\n  WHERE ((m.tenant_id = " + CURRENT_CLINIC
                    + ") AND (m.user_id = " + CURRENT_USER + ") AND m.active AND (m.accepted_at IS NOT NULL)"
                    + " AND ('ADMIN_CLINICA'::text = ANY ((m.roles)::text[]))))))"));

    /**
     * Schemas other than {@code public}, which hold no clinic data and so have no Row Level Security. Every entry needs a
     * reason, and its tables and grants are checked one by one: {@code scheduler} holds ShedLock's lock rows (V005,
     * ADR 0013).
     */
    private static final Map<String, String> SCHEMA_EXCEPTIONS =
            Map.of("scheduler", "locks of scheduled tasks, without clinic data (V005, ADR 0013)");

    /** The only privileges anyone but the owner has in {@code scheduler}: the application's, on its lock table. */
    private static final Map<String, Set<String>> SCHEDULER_TABLE_PRIVILEGES =
            Map.of(APP_USER, Set.of("SELECT", "INSERT", "UPDATE"), PLATFORM_USER, Set.of());

    private static final List<String> TABLE_PRIVILEGES =
            List.of("SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER");

    @Autowired
    private Flyway flyway;

    private Connection connection;

    @BeforeEach
    void connect() throws SQLException {
        connection = connectAsApplication();
    }

    @AfterEach
    void disconnect() throws SQLException {
        connection.close();
    }

    @Test
    void everyTableIsIsolatedByClinic() throws SQLException {
        TenantIsolationInspector inspector = new TenantIsolationInspector(
                connection,
                SCHEMA,
                TENANT_COLUMN_EXCEPTIONS,
                Set.of(flyway.getConfiguration().getTable(), EVENT_PUBLICATIONS),
                ALLOWED_POLICIES,
                APPLICATION_READ_POLICIES,
                APPLICATION_INSERT_POLICIES,
                USER_ISOLATED_TABLES);

        assertThat(inspector.tables()).as("tables of schema %s", SCHEMA).contains("clinic", "user_account");
        assertThat(inspector.problems())
                .as("tables not isolated by clinic; create them as described in docs/plan/M01-clinicas-multitenant.md")
                .isEmpty();
    }

    /** Without isolation, its columns and grants are exactly these, and the platform's role has none. */
    @Test
    void theEventPublicationsHaveExactColumnsAndGrants() throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT attname FROM pg_attribute"
                                + " WHERE attrelid = 'public.event_publication'::regclass AND attnum > 0 AND NOT attisdropped");
                ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                columns.add(rows.getString(1));
            }
        }
        assertThat(columns)
                .containsExactlyInAnyOrder(
                        "id",
                        "listener_id",
                        "event_type",
                        "serialized_event",
                        "publication_date",
                        "completion_date",
                        "status",
                        "completion_attempts",
                        "last_resubmission_date");
        assertThat(privilegesOn("public." + EVENT_PUBLICATIONS, APP_USER))
                .containsExactlyInAnyOrder("SELECT", "INSERT", "UPDATE", "DELETE");
        assertThat(privilegesOn("public." + EVENT_PUBLICATIONS, PLATFORM_USER)).isEmpty();
    }

    /** A table outside {@code public} escapes the check above: only the listed schemas may exist. */
    @Test
    void noSchemaOtherThanPublicAndTheListedExceptions() throws SQLException {
        List<String> schemas = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT nspname FROM pg_namespace"
                        // Names starting with pg_ are reserved to PostgreSQL (pg_catalog, pg_toast, pg_temp_N…).
                        + " WHERE left(nspname, 3) <> 'pg_' AND nspname <> 'information_schema'"
                        + " ORDER BY nspname");
                ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                schemas.add(rows.getString(1));
            }
        }

        Set<String> allowed = new HashSet<>(SCHEMA_EXCEPTIONS.keySet());
        allowed.add(SCHEMA);
        assertThat(schemas)
                .as("schemas; a new one needs its own reason in SCHEMA_EXCEPTIONS")
                .containsExactlyInAnyOrderElementsOf(allowed);
    }

    /**
     * The checks below are written for {@code scheduler} alone: a new entry in {@link #SCHEMA_EXCEPTIONS} needs checks of
     * its own, or its tables and grants would go unchecked.
     */
    @Test
    void everySchemaExceptionHasItsOwnChecks() {
        assertThat(SCHEMA_EXCEPTIONS.keySet())
                .as("schema exceptions; add checks of its tables, functions and grants for a new one")
                .containsExactly("scheduler");
    }

    /**
     * The scheduler schema holds the lock table alone, and no function, and the application can only use it, not change
     * it.
     */
    @Test
    void schedulerSchemaHoldsOnlyTheLockTableWithExactGrants() throws SQLException {
        List<String> objects = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT c.relname FROM pg_class c"
                        + " JOIN pg_namespace n ON n.oid = c.relnamespace"
                        + " WHERE n.nspname = 'scheduler' AND c.relkind IN ('r', 'p', 'v', 'm', 'f', 'S')");
                ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                objects.add(rows.getString(1));
            }
        }
        assertThat(objects)
                .as("tables, views and sequences of schema scheduler")
                .containsExactly("shedlock");
        try (PreparedStatement statement = connection.prepareStatement("SELECT count(*) FROM pg_proc p"
                        + " JOIN pg_namespace n ON n.oid = p.pronamespace WHERE n.nspname = 'scheduler'");
                ResultSet count = statement.executeQuery()) {
            count.next();
            assertThat(count.getLong(1)).as("functions of schema scheduler").isZero();
        }

        for (Map.Entry<String, Set<String>> role : SCHEDULER_TABLE_PRIVILEGES.entrySet()) {
            assertThat(privilegesOn("scheduler.shedlock", role.getKey()))
                    .as("privileges of %s on scheduler.shedlock", role.getKey())
                    .isEqualTo(role.getValue());
            assertThat(hasPrivilege("has_schema_privilege", role.getKey(), "scheduler", "CREATE"))
                    .as("%s can create objects in scheduler", role.getKey())
                    .isFalse();
        }
        assertThat(hasPrivilege("has_schema_privilege", APP_USER, "scheduler", "USAGE"))
                .isTrue();
        assertThat(hasPrivilege("has_schema_privilege", PLATFORM_USER, "scheduler", "USAGE"))
                .isFalse();
    }

    @Test
    void applicationRoleDoesNotBypassRowLevelSecurity() throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT rolsuper, rolbypassrls FROM pg_roles WHERE rolname = ?")) {
            statement.setString(1, APP_USER);
            try (ResultSet role = statement.executeQuery()) {
                assertThat(role.next()).isTrue();
                assertThat(role.getBoolean("rolsuper")).isFalse();
                assertThat(role.getBoolean("rolbypassrls")).isFalse();
            }
        }
    }

    @Test
    void applicationRoleOwnsNothing() throws SQLException {
        // Ownership of any object (table, view, sequence, function, type, schema, database) is an 'o' entry in
        // pg_shdepend, whichever database of the cluster the object lives in.
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT count(*) FROM pg_shdepend WHERE deptype = 'o'"
                        + " AND refclassid = 'pg_authid'::regclass"
                        + " AND refobjid = (SELECT oid FROM pg_roles WHERE rolname = ?)")) {
            statement.setString(1, APP_USER);
            try (ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getLong(1)).isZero();
            }
        }
    }

    /** {@code function} is one of PostgreSQL's privilege functions: never a value from outside the test. */
    private Set<String> privilegesOn(String table, String role) throws SQLException {
        Set<String> granted = new HashSet<>();
        for (String privilege : TABLE_PRIVILEGES) {
            if (hasPrivilege("has_table_privilege", role, table, privilege)) {
                granted.add(privilege);
            }
        }
        return granted;
    }

    private boolean hasPrivilege(String function, String role, String object, String privilege) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT %s(?, ?, ?)".formatted(privilegeFunction(function)))) {
            statement.setString(1, role);
            statement.setString(2, object);
            statement.setString(3, privilege);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getBoolean(1);
            }
        }
    }

    private static String privilegeFunction(String function) {
        if (!Set.of("has_table_privilege", "has_schema_privilege").contains(function)) {
            throw new IllegalArgumentException("not a privilege function: " + function);
        }
        return function;
    }
}
