package app.dentasoft.tenancy.web;

import static app.dentasoft.SecurityResponses.assertForbidden;
import static app.dentasoft.TestPostgresConfiguration.APP_USER;
import static app.dentasoft.TestPostgresConfiguration.connectAsOwner;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestTokens;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.identity.PractitionerSpecialty;
import app.dentasoft.identity.persistence.PractitionerRole;
import app.dentasoft.identity.persistence.PractitionerRoleRepository;
import app.dentasoft.identity.persistence.PractitionerRoleStatus;
import app.dentasoft.scheduling.persistence.PractitionerSchedule;
import app.dentasoft.scheduling.persistence.PractitionerScheduleRepository;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.ClinicTransactions;
import app.dentasoft.tenancy.SetupStep;
import app.dentasoft.tenancy.TenancyTestDatabase;
import app.dentasoft.tenancy.persistence.HoursOfOperation;
import app.dentasoft.tenancy.persistence.HoursOfOperationRepository;
import app.dentasoft.tenancy.persistence.Location;
import app.dentasoft.tenancy.persistence.LocationRepository;
import app.dentasoft.tenancy.persistence.LocationStatus;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * {@code GET /api/v1/clinic/setup} (M00-T29): what counts as done in each step, only with the active clinic's data, only
 * for its administrator, and without one step that fails taking the others with it.
 */
@IntegrationTest
@AutoConfigureMockMvc
class ClinicSetupApiTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000029a1");
    private static final UUID COLLEAGUE = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000029a2");
    private static final List<UUID> USERS = List.of(ADMIN, COLLEAGUE);
    private static final String DONE = "DONE";
    private static final String PENDING = "PENDING";

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private ClinicTransactions transactions;

    @Autowired
    private HoursOfOperationRepository hours;

    @Autowired
    private LocationRepository rooms;

    @Autowired
    private PractitionerRoleRepository practitioners;

    @Autowired
    private PractitionerScheduleRepository schedules;

    @Autowired
    private EntityManagerFactory entityManagers;

    /** The same administrator in both clinics, as whoever changes from one to the other. */
    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        for (UUID user : USERS) {
            IdentityTestDatabase.insertUser(user);
        }
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        IdentityTestDatabase.insertMembership(CLINIC_B, ADMIN, ClinicRole.ADMIN_CLINICA, true);
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "practitioner_schedule",
                "practitioner_role",
                "location",
                "clinic_hours_of_operation",
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @Test
    void aNewClinicHasEverythingPendingInOrder() {
        MvcTestResult setup = setup(CLINIC_A);

        assertThat(setup).hasStatusOk().bodyJson().isStrictlyEqualTo("""
                [{"step": "OPENING_HOURS", "state": "PENDING"}, {"step": "ROOMS", "state": "PENDING"},
                 {"step": "TEAM", "state": "PENDING"}, {"step": "PRACTITIONERS", "state": "PENDING"},
                 {"step": "SCHEDULES", "state": "PENDING"}]
                """);
    }

    /** Isolation: what one clinic has never counts in the other, whichever is asked. */
    @Test
    void eachClinicOnlyCountsItsOwnData() throws SQLException {
        complete(CLINIC_A);

        assertThat(states(setup(CLINIC_A)))
                .containsOnlyKeys(SetupStep.values())
                .allSatisfy((step, state) -> assertThat(state).as(step.name()).isEqualTo(DONE));
        assertThat(states(setup(CLINIC_B)).values()).containsOnly(PENDING);
    }

    @Test
    void whatIsNoLongerActiveDoesNotCount() throws SQLException {
        complete(CLINIC_A);
        IdentityTestDatabase.setMembershipActive(CLINIC_A, COLLEAGUE, false);
        transactions.run(CLINIC_A, () -> {
            hours.deleteAll();
            rooms.findAll().forEach(room -> room.setStatus(LocationStatus.INACTIVE));
            practitioners.findAll().forEach(one -> one.setStatus(PractitionerRoleStatus.INACTIVE));
        });

        // The schedule is still there, but nobody active works it.
        assertThat(states(setup(CLINIC_A)).values()).containsOnly(PENDING);
    }

    @Test
    void anInvitationNotAcceptedYetIsEnoughForTheTeam() throws SQLException {
        IdentityTestDatabase.insertInvitation(CLINIC_A, COLLEAGUE, ClinicRole.RECEPCION);

        assertThat(states(setup(CLINIC_A))).containsEntry(SetupStep.TEAM, DONE);
    }

    /** A second one without a schedule, as a visiting dentist, does not bring the step back. */
    @Test
    void onePractitionerWithAScheduleIsEnough() {
        transactions.run(CLINIC_A, () -> {
            schedule(practitioner("Dra. Pruebas"), null);
            practitioner("Dr. Ensayos");
        });

        assertThat(states(setup(CLINIC_A))).containsEntry(SetupStep.SCHEDULES, DONE);
    }

    @ParameterizedTest
    @CsvSource({"-1, PENDING", "0, DONE", "1, DONE"})
    void aScheduleCountsUntilItsLastDay(int daysFromToday, String expected) {
        LocalDate last = LocalDate.now(ZoneId.of("Europe/Madrid")).plusDays(daysFromToday);
        transactions.run(CLINIC_A, () -> schedule(practitioner("Dra. Pruebas"), last));

        assertThat(states(setup(CLINIC_A))).containsEntry(SetupStep.SCHEDULES, expected);
    }

    @Test
    void aRemovedScheduleDoesNotCount() {
        transactions.run(
                CLINIC_A, () -> schedule(practitioner("Dra. Pruebas"), null).remove(ADMIN, Instant.now()));

        assertThat(states(setup(CLINIC_A))).containsEntry(SetupStep.SCHEDULES, PENDING);
    }

    /**
     * PostgreSQL itself refuses the query of a step, and then every later one of the same transaction: the others are
     * right only because each has its own. The first one is among them, so that there is always something after it.
     */
    @ParameterizedTest
    @CsvSource({"clinic_hours_of_operation, OPENING_HOURS", "location, ROOMS", "practitioner_schedule, SCHEDULES"})
    void aStepWhoseQueryFailsDoesNotStopTheOthers(String table, SetupStep failed) throws SQLException {
        complete(CLINIC_A);

        withoutReading(table, () -> {
            MvcTestResult setup = setup(CLINIC_A);

            assertThat(setup).hasStatusOk();
            assertThat(states(setup))
                    .hasSize(SetupStep.values().length)
                    .allSatisfy((step, state) ->
                            assertThat(state).as(step.name()).isEqualTo(step == failed ? "UNKNOWN" : DONE));
        });
        assertThat(states(setup(CLINIC_A)).values()).containsOnly(DONE);
    }

    /** Opening the home page is not reading anyone's record: no entry in the audit log, and no record read at all. */
    @Test
    void askingLeavesNoTraceInTheAuditLogAndReadsNoRecord() throws SQLException {
        complete(CLINIC_A);
        int before = TenancyTestDatabase.countRows("audit_log", CLINIC_A);
        Statistics statistics = entityManagers.unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            statistics.clear();

            assertThat(states(setup(CLINIC_A)).values()).containsOnly(DONE);

            assertThat(statistics.getQueryExecutionCount()).isPositive();
            assertThat(statistics.getEntityLoadCount()).isZero();
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
        assertThat(before).isPositive();
        assertThat(TenancyTestDatabase.countRows("audit_log", CLINIC_A)).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource(value = ClinicRole.class, mode = EnumSource.Mode.EXCLUDE, names = "ADMIN_CLINICA")
    void onlyTheAdministratorAsks(ClinicRole role) throws SQLException {
        IdentityTestDatabase.setRoles(CLINIC_A, ADMIN, java.util.Set.of(role));

        assertForbidden(setup(CLINIC_A));
    }

    @Test
    void nobodyAsksAboutAClinicThatIsNotTheirs() throws SQLException {
        IdentityTestDatabase.setMembershipActive(CLINIC_B, ADMIN, false);

        assertForbidden(setup(CLINIC_B));
    }

    // --- Helpers ---

    private void complete(UUID clinic) throws SQLException {
        IdentityTestDatabase.insertMembership(clinic, COLLEAGUE, ClinicRole.RECEPCION, true);
        transactions.run(clinic, () -> {
            hours.save(new HoursOfOperation(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(14, 0)));
            rooms.save(new Location("Gabinete 1", null));
            schedule(practitioner("Dra. Pruebas"), null);
        });
    }

    private UUID practitioner(String name) {
        return practitioners
                .save(new PractitionerRole(null, name, PractitionerSpecialty.DENTAL_HYGIENE, "#1E88E5"))
                .getId();
    }

    private PractitionerSchedule schedule(UUID practitioner, @Nullable LocalDate validTo) {
        return schedules.save(new PractitionerSchedule(
                practitioner,
                DayOfWeek.MONDAY,
                LocalTime.of(9, 0),
                LocalTime.of(13, 0),
                LocalDate.of(2026, 1, 1),
                validTo));
    }

    private MvcTestResult setup(UUID clinic) {
        return mvc.get()
                .uri("/api/v1/clinic/setup")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(ADMIN).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .exchange();
    }

    private static Map<SetupStep, String> states(MvcTestResult setup) {
        String body = new String(setup.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        List<Map<String, String>> steps = JsonPath.read(body, "$");
        Map<SetupStep, String> states = new EnumMap<>(SetupStep.class);
        steps.forEach(step -> states.put(SetupStep.valueOf(step.get("step")), step.get("state")));
        return states;
    }

    /**
     * Runs {@code action} while the application may not read {@code table}; given back afterwards, whatever happens.
     * Tests run one at a time, so no other test sees it. {@code table} is only ever written in this class.
     */
    private static void withoutReading(String table, Runnable action) throws SQLException {
        try (Connection owner = connectAsOwner();
                Statement statement = owner.createStatement()) {
            statement.execute("REVOKE SELECT ON %s FROM %s".formatted(table, APP_USER));
            try {
                action.run();
            } finally {
                statement.execute("GRANT SELECT ON %s TO %s".formatted(table, APP_USER));
            }
        }
    }
}
