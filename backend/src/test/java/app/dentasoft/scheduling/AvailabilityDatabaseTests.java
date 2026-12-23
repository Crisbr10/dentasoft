package app.dentasoft.scheduling;

import static app.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;

/**
 * What the database itself guarantees for schedules, blocks and the settings of the search (V031, ADR 0040): plain SQL
 * as the application's role.
 */
@IntegrationTest
class AvailabilityDatabaseTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();

    private static final UUID USER = id(99);
    private static final UUID PRACTITIONER = id(2);
    private static final UUID OTHER_PRACTITIONER = id(3);
    private static final UUID ROOM = id(4);
    private static final UUID PRACTITIONER_B = id(12);
    private static final UUID ROOM_B = id(14);

    private static final String FOREIGN_KEY_VIOLATION = "23503";
    private static final String CHECK_VIOLATION = "23514";
    private static final String EXCLUSION_VIOLATION = "23P01";
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    private static final String SCHEDULE_OVERLAP = "practitioner_schedule_overlap_excl";

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        seedClinic(CLINIC_A, List.of(PRACTITIONER, OTHER_PRACTITIONER), List.of(ROOM));
        seedClinic(CLINIC_B, List.of(PRACTITIONER_B), List.of(ROOM_B));
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "availability_block", "practitioner_schedule", "clinic_settings", "practitioner_role", "location"));
    }

    /** Against Monday 09:00 to 14:00 from 2030-01-01 to 2030-06-30: overlapping times while both are valid. */
    @ParameterizedTest
    @CsvSource({
        "08:00,09:30,2030-01-01,",
        "13:00,15:00,2029-01-01,2030-01-01",
        "10:00,11:00,2030-06-30,2030-12-31",
        "09:00,14:00,2030-03-01,2030-03-31",
        "07:00,20:00,2029-01-01,"
    })
    void overlappingSlotsOfAPractitionerAreRefused(String start, String end, String from, @Nullable String to)
            throws SQLException {
        insertSchedule(schedule("09:00", "14:00", "2030-01-01", "2030-06-30"));

        assertRejected(EXCLUSION_VIOLATION, SCHEDULE_OVERLAP, scheduleSql(schedule(start, end, from, to)));
    }

    /** A slot without an end crosses every later one. */
    @Test
    void aSlotWithoutAnEndOverlapsEveryLaterOne() throws SQLException {
        insertSchedule(schedule("09:00", "14:00", "2030-01-01", null));

        assertRejected(
                EXCLUSION_VIOLATION, SCHEDULE_OVERLAP, scheduleSql(schedule("10:00", "11:00", "2045-01-01", null)));
    }

    @Test
    void slotsThatDoNotOverlapAreAllowed() throws SQLException {
        insertSchedule(schedule("09:00", "14:00", "2030-01-01", "2030-06-30"));

        // Right after, on another day, before or after the validity, of another practitioner.
        insertSchedule(schedule("14:00", "18:00", "2030-01-01", "2030-06-30"));
        insertSchedule(with(schedule("09:00", "14:00", "2030-01-01", "2030-06-30"), "day_of_week", "2"));
        insertSchedule(schedule("09:00", "14:00", "2029-01-01", "2029-12-31"));
        insertSchedule(schedule("09:00", "14:00", "2030-07-01", null));
        insertSchedule(with(
                schedule("09:00", "14:00", "2030-01-01", "2030-06-30"),
                "practitioner_role_id",
                quoted(OTHER_PRACTITIONER)));
    }

    @Test
    void aRemovedSlotNoLongerOverlaps() throws SQLException {
        UUID removed = insertSchedule(schedule("09:00", "14:00", "2030-01-01", null));
        update(
                CLINIC_A,
                "UPDATE practitioner_schedule SET deleted_at = now(), deleted_by = " + quoted(USER) + " WHERE id = "
                        + quoted(removed));

        insertSchedule(schedule("09:00", "14:00", "2030-01-01", null));
    }

    @ParameterizedTest
    @CsvSource(
            quoteCharacter = '"',
            value = {
                "day_of_week,0,practitioner_schedule_day_of_week_check",
                "day_of_week,8,practitioner_schedule_day_of_week_check",
                "end_time,'09:00',practitioner_schedule_times_check",
                "end_time,'08:00',practitioner_schedule_times_check",
                "end_time,'10:00:30',practitioner_schedule_minutes_check",
                "valid_to,'2029-12-31',practitioner_schedule_validity_check",
                "deleted_at,now(),practitioner_schedule_deleted_check"
            })
    void invalidSchedulesAreRefused(String column, String value, String constraint) {
        assertRejected(
                CHECK_VIOLATION,
                constraint,
                scheduleSql(with(schedule("09:00", "14:00", "2030-01-01", null), column, value)));
    }

    @ParameterizedTest
    @CsvSource({
        "PRACTITIONER,practitioner,",
        "ROOM,,room",
        "CLINIC,,",
    })
    void aBlockReferencesExactlyWhatItsScopeNames(String scope, @Nullable String practitioner, @Nullable String room)
            throws SQLException {
        insertBlock(block(scope, practitioner != null, room != null));
    }

    @ParameterizedTest
    @CsvSource({
        "PRACTITIONER,false,false",
        "PRACTITIONER,true,true",
        "ROOM,false,false",
        "ROOM,true,true",
        "CLINIC,true,false",
        "CLINIC,false,true",
        "OTHER,false,false"
    })
    void aBlockWithTheWrongReferencesIsRefused(String scope, boolean practitioner, boolean room) {
        assertRejected(CHECK_VIOLATION, "availability_block_scope_check", blockSql(block(scope, practitioner, room)));
    }

    @ParameterizedTest
    @CsvSource(
            quoteCharacter = '"',
            value = {
                "reason,'SICK',availability_block_reason_check",
                "ends_at,'2030-03-04 09:00+00',availability_block_interval_check",
                "ends_at,'2031-03-06 09:00+00',availability_block_duration_check",
                "deleted_by," + "'5f0c2b1e-0000-4000-8000-0000000a0099',availability_block_deleted_check"
            })
    void invalidBlocksAreRefused(String column, String value, String constraint) {
        assertRejected(CHECK_VIOLATION, constraint, blockSql(with(block("CLINIC", false, false), column, value)));
    }

    @Test
    void aBlockLastsUpToAYear() throws SQLException {
        insertBlock(with(block("CLINIC", false, false), "ends_at", "'2031-03-05 09:00+00'"));
    }

    @Test
    void nothingPointsToAnotherClinicsRecords() {
        assertRejected(
                FOREIGN_KEY_VIOLATION,
                "practitioner_schedule_practitioner_role_fkey",
                scheduleSql(with(
                        schedule("09:00", "14:00", "2030-01-01", null),
                        "practitioner_role_id",
                        quoted(PRACTITIONER_B))));
        assertRejected(
                FOREIGN_KEY_VIOLATION,
                "availability_block_practitioner_role_fkey",
                blockSql(with(block("PRACTITIONER", true, false), "practitioner_role_id", quoted(PRACTITIONER_B))));
        assertRejected(
                FOREIGN_KEY_VIOLATION,
                "availability_block_location_fkey",
                blockSql(with(block("ROOM", false, true), "location_id", quoted(ROOM_B))));
    }

    @Test
    void neitherIsDeletedNorMovedToAnotherPractitionerDayOrScope() throws SQLException {
        UUID schedule = insertSchedule(schedule("09:00", "14:00", "2030-01-01", null));
        UUID block = insertBlock(block("PRACTITIONER", true, false));

        for (String sql : List.of(
                "DELETE FROM practitioner_schedule WHERE id = " + quoted(schedule),
                "UPDATE practitioner_schedule SET day_of_week = 2 WHERE id = " + quoted(schedule),
                "UPDATE practitioner_schedule SET practitioner_role_id = " + quoted(OTHER_PRACTITIONER) + " WHERE id = "
                        + quoted(schedule),
                "DELETE FROM availability_block WHERE id = " + quoted(block),
                "UPDATE availability_block SET scope = 'CLINIC', practitioner_role_id = NULL WHERE id = "
                        + quoted(block),
                "UPDATE availability_block SET practitioner_role_id = " + quoted(OTHER_PRACTITIONER) + " WHERE id = "
                        + quoted(block))) {
            assertRejected(INSUFFICIENT_PRIVILEGE, null, sql);
        }
    }

    @Test
    void theSearchSettingsHaveTheirDefaults() throws SQLException {
        update(
                CLINIC_A,
                "INSERT INTO clinic_settings (id, tenant_id, created_at, updated_at) VALUES (gen_random_uuid(), "
                        + quoted(CLINIC_A) + ", now(), now())");

        try (Connection connection = inClinic(CLINIC_A);
                Statement statement = connection.createStatement();
                ResultSet row = statement.executeQuery(
                        "SELECT slot_step_minutes, afternoon_starts_at::text, default_agenda_view FROM clinic_settings")) {
            assertThat(row.next()).isTrue();
            assertThat(row.getInt(1)).isEqualTo(15);
            assertThat(row.getString(2)).isEqualTo("14:00:00");
            assertThat(row.getString(3)).isEqualTo("DAY");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "1", "7", "45", "90"})
    void theStepDividesAnHour(String step) {
        assertRejected(
                CHECK_VIOLATION,
                "clinic_settings_slot_step_minutes_check",
                "INSERT INTO clinic_settings (id, tenant_id, slot_step_minutes, created_at, updated_at) VALUES"
                        + " (gen_random_uuid(), " + quoted(CLINIC_A) + ", " + step + ", now(), now())");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONTH", "day", ""})
    void theClinicsDefaultAgendaViewIsOneOfTheKnownViews(String view) {
        assertRejected(
                CHECK_VIOLATION,
                "clinic_settings_default_agenda_view_check",
                "INSERT INTO clinic_settings (id, tenant_id, default_agenda_view, created_at, updated_at) VALUES"
                        + " (gen_random_uuid(), " + quoted(CLINIC_A) + ", '" + view + "', now(), now())");
    }

    @Test
    void theAfternoonStartsAtAWholeMinute() {
        assertRejected(
                CHECK_VIOLATION,
                "clinic_settings_afternoon_starts_at_check",
                "INSERT INTO clinic_settings (id, tenant_id, afternoon_starts_at, created_at, updated_at) VALUES"
                        + " (gen_random_uuid(), " + quoted(CLINIC_A) + ", '14:00:30', now(), now())");
    }

    private static void seedClinic(UUID clinic, List<UUID> practitioners, List<UUID> rooms) throws SQLException {
        for (UUID practitioner : practitioners) {
            update(
                    clinic,
                    "INSERT INTO practitioner_role (id, tenant_id, display_name, specialty, agenda_color, created_at,"
                            + " updated_at) VALUES (" + quoted(practitioner) + ", " + quoted(clinic)
                            + ", 'Dra. Pruebas', 'DENTAL_HYGIENE', '#1E88E5', now(), now())");
        }
        for (UUID room : rooms) {
            update(
                    clinic,
                    "INSERT INTO location (id, tenant_id, name, created_at, updated_at) VALUES (" + quoted(room) + ", "
                            + quoted(clinic) + ", 'Gabinete " + room + "', now(), now())");
        }
    }

    /** A Monday slot of {@link #PRACTITIONER} in clinic A: column to SQL literal. */
    private static Map<String, String> schedule(String start, String end, String from, @Nullable String to) {
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("tenant_id", quoted(CLINIC_A));
        columns.put("practitioner_role_id", quoted(PRACTITIONER));
        columns.put("day_of_week", "1");
        columns.put("start_time", "'" + start + "'");
        columns.put("end_time", "'" + end + "'");
        columns.put("valid_from", "'" + from + "'");
        columns.put("valid_to", to == null ? "NULL" : "'" + to + "'");
        return columns;
    }

    /** A block of clinic A from 2030-03-04 09:00 UTC to 18:00. */
    private static Map<String, String> block(String scope, boolean practitioner, boolean room) {
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("tenant_id", quoted(CLINIC_A));
        columns.put("scope", "'" + scope + "'");
        columns.put("practitioner_role_id", practitioner ? quoted(PRACTITIONER) : "NULL");
        columns.put("location_id", room ? quoted(ROOM) : "NULL");
        columns.put("reason", "'HOLIDAY'");
        columns.put("starts_at", "'2030-03-04 09:00+00'");
        columns.put("ends_at", "'2030-03-04 18:00+00'");
        return columns;
    }

    private static Map<String, String> with(Map<String, String> columns, String column, String value) {
        columns.put(column, value);
        return columns;
    }

    private static UUID insertSchedule(Map<String, String> columns) throws SQLException {
        UUID id = UUID.randomUUID();
        update(CLINIC_A, insertSql("practitioner_schedule", id, columns));
        return id;
    }

    private static UUID insertBlock(Map<String, String> columns) throws SQLException {
        UUID id = UUID.randomUUID();
        update(CLINIC_A, insertSql("availability_block", id, columns));
        return id;
    }

    private static String scheduleSql(Map<String, String> columns) {
        return insertSql("practitioner_schedule", UUID.randomUUID(), columns);
    }

    private static String blockSql(Map<String, String> columns) {
        return insertSql("availability_block", UUID.randomUUID(), columns);
    }

    private static String insertSql(String table, UUID id, Map<String, String> columns) {
        return "INSERT INTO " + table + " (id, created_at, updated_at, " + String.join(", ", columns.keySet())
                + ") VALUES (" + quoted(id) + ", now(), now(), " + String.join(", ", columns.values()) + ")";
    }

    private static String quoted(UUID id) {
        return "'" + id + "'";
    }

    private static UUID id(int n) {
        return UUID.fromString("5f0c2b1e-0000-4000-8000-0000000a%04d".formatted(n));
    }

    private static void assertRejected(String sqlState, @Nullable String constraint, String sql) {
        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> update(CLINIC_A, sql))
                .satisfies(error -> {
                    assertThat(error.getSQLState()).as(sql).isEqualTo(sqlState);
                    if (constraint != null) {
                        assertThat(error.getServerErrorMessage().getConstraint())
                                .as(sql)
                                .isEqualTo(constraint);
                    }
                });
    }

    private static void update(UUID clinic, String sql) throws SQLException {
        try (Connection connection = inClinic(clinic);
                Statement statement = connection.createStatement()) {
            assertThat(statement.executeUpdate(sql)).as(sql).isOne();
            connection.commit();
        }
    }

    /** A transaction of the application in {@code clinic}, as the application opens one for {@link #USER}. */
    private static Connection inClinic(UUID clinic) throws SQLException {
        Connection connection = connectAsApplication();
        connection.setAutoCommit(false);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT set_config('app.tenant_id', ?, true), set_config('app.user_id', ?, true)")) {
            statement.setString(1, clinic.toString());
            statement.setString(2, USER.toString());
            statement.execute();
        }
        return connection;
    }
}
