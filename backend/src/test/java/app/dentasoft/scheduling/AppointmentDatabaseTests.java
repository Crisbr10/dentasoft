package app.dentasoft.scheduling;

import static app.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.groups.Tuple.tuple;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;

/**
 * What the database itself guarantees for appointments (V027, V028 and V032; ADR 0037, ADR 0038 and ADR 0042), whatever the application does: plain SQL as
 * the application's role, so nothing checks an overlap before PostgreSQL.
 */
@IntegrationTest
class AppointmentDatabaseTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();

    private static final UUID USER = id(99);
    private static final UUID PATIENT = id(1);
    private static final UUID PRACTITIONER = id(2);
    private static final UUID OTHER_PRACTITIONER = id(3);
    private static final UUID ROOM = id(4);
    private static final UUID OTHER_ROOM = id(5);
    private static final UUID PATIENT_B = id(11);
    private static final UUID PRACTITIONER_B = id(12);
    private static final UUID ROOM_B = id(14);
    private static final UUID KEY = id(20);

    private static final String NOT_NULL_VIOLATION = "23502";
    private static final String FOREIGN_KEY_VIOLATION = "23503";
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String CHECK_VIOLATION = "23514";
    private static final String EXCLUSION_VIOLATION = "23P01";
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    private static final String PRACTITIONER_OVERLAP = "appointment_practitioner_overlap_excl";
    private static final String ROOM_OVERLAP = "appointment_location_overlap_excl";

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        seedClinic(CLINIC_A, PATIENT, List.of(PRACTITIONER, OTHER_PRACTITIONER), List.of(ROOM, OTHER_ROOM));
        seedClinic(CLINIC_B, PATIENT_B, List.of(PRACTITIONER_B), List.of(ROOM_B));
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(
                List.of("appointment_status_history", "appointment", "patient", "practitioner_role", "location"));
    }

    /** Starting before, starting later, inside, around, and exactly the same interval as 10:00 to 11:00. */
    @ParameterizedTest
    @CsvSource({"09:30,10:30", "10:30,11:30", "10:15,10:45", "09:00,12:00", "10:00,11:00"})
    void overlapsOfThePractitionerAreRefused(String start, String end) throws SQLException {
        insert(appointment("10:00", "11:00"));

        assertRejected(
                EXCLUSION_VIOLATION,
                PRACTITIONER_OVERLAP,
                insertSql(with(appointment(start, end), "location_id", quoted(OTHER_ROOM))));
    }

    @ParameterizedTest
    @CsvSource({"09:30,10:30", "10:30,11:30", "10:15,10:45", "09:00,12:00", "10:00,11:00"})
    void overlapsInTheRoomAreRefused(String start, String end) throws SQLException {
        insert(appointment("10:00", "11:00"));

        assertRejected(
                EXCLUSION_VIOLATION,
                ROOM_OVERLAP,
                insertSql(with(appointment(start, end), "practitioner_role_id", quoted(OTHER_PRACTITIONER))));
    }

    @Test
    void anotherPractitionerInAnotherRoomMayWorkAtTheSameTime() throws SQLException {
        insert(appointment("10:00", "11:00"));

        Map<String, String> other = appointment("10:00", "11:00");
        other.put("practitioner_role_id", quoted(OTHER_PRACTITIONER));
        other.put("location_id", quoted(OTHER_ROOM));
        insert(other);
    }

    @Test
    void anAppointmentMayStartWhenThePreviousOneEnds() throws SQLException {
        insert(appointment("10:00", "11:00"));

        insert(appointment("11:00", "12:00"));
        insert(appointment("09:00", "10:00"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELLED", "NO_SHOW"})
    void cancelledAndMissedAppointmentsFreeTheirSlot(String status) throws SQLException {
        insert(with(appointment("10:00", "11:00"), "status", "'" + status + "'"));

        insert(appointment("10:00", "11:00"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SCHEDULED", "CONFIRMED", "ARRIVED", "IN_PROGRESS", "FULFILLED"})
    void everyOtherStatusKeepsItsSlot(String status) throws SQLException {
        insert(with(appointment("10:00", "11:00"), "status", "'" + status + "'"));

        assertRejected(
                EXCLUSION_VIOLATION,
                PRACTITIONER_OVERLAP,
                insertSql(with(appointment("10:00", "11:00"), "location_id", quoted(OTHER_ROOM))));
        assertRejected(
                EXCLUSION_VIOLATION,
                ROOM_OVERLAP,
                insertSql(with(appointment("10:00", "11:00"), "practitioner_role_id", quoted(OTHER_PRACTITIONER))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELLED", "NO_SHOW"})
    void anAppointmentIsNotReactivatedOverATakenSlot(String status) throws SQLException {
        UUID freed = insert(with(appointment("10:00", "11:00"), "status", "'" + status + "'"));
        insert(with(appointment("10:00", "11:00"), "location_id", quoted(OTHER_ROOM)));

        assertRejected(
                EXCLUSION_VIOLATION,
                PRACTITIONER_OVERLAP,
                "UPDATE appointment SET status = 'SCHEDULED' WHERE id = " + quoted(freed));
    }

    @Test
    void anAppointmentIsNotMovedOverATakenSlot() throws SQLException {
        insert(appointment("10:00", "11:00"));
        UUID moved = insert(with(appointment("12:00", "13:00"), "location_id", quoted(OTHER_ROOM)));

        assertRejected(
                EXCLUSION_VIOLATION,
                PRACTITIONER_OVERLAP,
                "UPDATE appointment SET starts_at = " + at("10:30") + " WHERE id = " + quoted(moved));
    }

    /** Without a room nothing clashes in it, but the practitioner is still busy. */
    @Test
    void anAppointmentMayHaveNoRoomYet() throws SQLException {
        insert(with(appointment("10:00", "11:00"), "location_id", "NULL"));
        Map<String, String> other = with(appointment("10:00", "11:00"), "location_id", "NULL");
        other.put("practitioner_role_id", quoted(OTHER_PRACTITIONER));
        insert(other);

        assertRejected(
                EXCLUSION_VIOLATION,
                PRACTITIONER_OVERLAP,
                insertSql(with(appointment("10:30", "11:30"), "location_id", "NULL")));
    }

    /** The mark lets it overlap the practitioner's, whichever of the two has it, and never the room's. */
    @Test
    void aSpecialCaseOverlapsThePractitionerButNeverTheRoom() throws SQLException {
        insert(appointment("10:00", "11:00"));

        insert(with(specialCase(appointment("10:00", "11:00")), "location_id", quoted(OTHER_ROOM)));
        insert(with(specialCase(appointment("10:00", "11:00")), "location_id", "NULL"));
        assertRejected(EXCLUSION_VIOLATION, ROOM_OVERLAP, insertSql(specialCase(appointment("10:30", "11:30"))));
    }

    @Test
    void theMarkIsNotClearedOverATakenSlot() throws SQLException {
        insert(appointment("10:00", "11:00"));
        UUID marked = insert(with(specialCase(appointment("10:00", "11:00")), "location_id", "NULL"));

        assertRejected(
                EXCLUSION_VIOLATION,
                PRACTITIONER_OVERLAP,
                "UPDATE appointment SET special_case = false, special_case_reason = NULL, special_case_marked_by = NULL,"
                        + " special_case_marked_at = NULL WHERE id = " + quoted(marked));
    }

    @ParameterizedTest
    @ValueSource(strings = {"special_case_reason", "special_case_marked_at", "special_case_marked_by"})
    void aSpecialCaseNeedsItsReasonItsAuthorAndItsTime(String column) {
        assertRejected(
                CHECK_VIOLATION,
                "appointment_special_case_check",
                insertSql(with(specialCase(appointment("10:00", "11:00")), column, "NULL")));
    }

    @ParameterizedTest
    @CsvSource(
            quoteCharacter = '"',
            value = {
                "special_case_reason, 'v1:YWJj'",
                "special_case_marked_at, now()",
                "special_case_marked_by, '5f0c2b1e-0000-4000-8000-0000000a0099'"
            })
    void anOrdinaryAppointmentHasNothingOfASpecialCase(String column, String value) {
        assertRejected(
                CHECK_VIOLATION,
                "appointment_special_case_check",
                insertSql(with(appointment("10:00", "11:00"), column, value)));
    }

    @Test
    void theReasonOfASpecialCaseIsEncrypted() {
        assertRejected(
                CHECK_VIOLATION,
                "appointment_special_case_reason_encrypted_check",
                insertSql(with(specialCase(appointment("10:00", "11:00")), "special_case_reason", "'dolor'")));
    }

    @Test
    void nobodyMarksASpecialCaseInAnotherUsersName() {
        assertRejected(
                INSUFFICIENT_PRIVILEGE,
                null,
                insertSql(with(specialCase(appointment("10:00", "11:00")), "special_case_marked_by", quoted(id(98)))));
    }

    /** Marking, marking again and clearing: one entry each, with its subtype, its user and nothing of the reason. */
    @Test
    void theDatabaseRecordsEveryChangeOfTheMark() throws SQLException {
        UUID marked = insert(specialCase(appointment("10:00", "11:00")));
        update(CLINIC_A, "UPDATE appointment SET notes = 'v1:YWJj' WHERE id = " + quoted(marked));
        // The same reason encrypted again: not a new mark.
        update(CLINIC_A, "UPDATE appointment SET special_case_reason = 'v1:eHl6' WHERE id = " + quoted(marked));
        update(
                CLINIC_A,
                "UPDATE appointment SET special_case_reason = 'v1:ZGVm', special_case_marked_at = now() WHERE id = "
                        + quoted(marked));
        update(
                CLINIC_A,
                "UPDATE appointment SET special_case = false, special_case_reason = NULL, special_case_marked_by = NULL,"
                        + " special_case_marked_at = NULL WHERE id = " + quoted(marked));

        assertThat(AuditLogDatabase.entries(CLINIC_A, marked))
                .extracting(StoredEntry::action, StoredEntry::actorId, StoredEntry::details)
                .containsExactly(
                        tuple("UPDATE", USER, "{\"subtype\": \"APPOINTMENT_SPECIAL_CASE_MARKED\"}"),
                        tuple("UPDATE", USER, "{\"subtype\": \"APPOINTMENT_SPECIAL_CASE_MARKED\"}"),
                        tuple("UPDATE", USER, "{\"subtype\": \"APPOINTMENT_SPECIAL_CASE_CLEARED\"}"));
    }

    @Test
    void theHistoryOfStatusesIsOnlyAddedTo() throws SQLException {
        UUID appointment = insert(appointment("10:00", "11:00"));
        update(CLINIC_A, historySql(CLINIC_A, appointment, "NULL", "'SCHEDULED'"));

        assertRejected(INSUFFICIENT_PRIVILEGE, null, "UPDATE appointment_status_history SET to_status = 'CONFIRMED'");
        assertRejected(INSUFFICIENT_PRIVILEGE, null, "DELETE FROM appointment_status_history");
        assertRejected(
                CHECK_VIOLATION,
                "appointment_status_history_change_check",
                historySql(CLINIC_A, appointment, "'ARRIVED'", "'ARRIVED'"));
        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> update(CLINIC_B, historySql(CLINIC_B, appointment, "NULL", "'SCHEDULED'")))
                .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(FOREIGN_KEY_VIOLATION));
    }

    /** The second writer waits for the first, and is refused only if the first commits. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void twoTransactionsAtOnceNeverBothTakeTheSlot(boolean firstCommits) throws Exception {
        try (Connection first = inClinic(CLINIC_A);
                Connection second = inClinic(CLINIC_A);
                Statement firstStatement = first.createStatement();
                Statement secondStatement = second.createStatement()) {
            firstStatement.executeUpdate(insertSql(appointment("10:00", "11:00")));
            CompletableFuture<String> waiting = CompletableFuture.supplyAsync(() -> {
                try {
                    secondStatement.executeUpdate(insertSql(appointment("10:30", "11:30")));
                    second.commit();
                    return "stored";
                } catch (SQLException e) {
                    return e.getSQLState();
                }
            });
            assertThatExceptionOfType(TimeoutException.class).isThrownBy(() -> waiting.get(500, TimeUnit.MILLISECONDS));
            if (firstCommits) {
                first.commit();
            } else {
                first.rollback();
            }

            assertThat(waiting.get(10, TimeUnit.SECONDS)).isEqualTo(firstCommits ? EXCLUSION_VIOLATION : "stored");
        }
    }

    @ParameterizedTest
    @CsvSource({
        "ends_at, 2030-03-04 10:00+00, appointment_interval_check",
        "ends_at, 2030-03-04 09:59+00, appointment_interval_check",
        "ends_at, 2030-03-04 22:00:01+00, appointment_duration_check",
        "ends_at, infinity, appointment_duration_check",
        "starts_at, -infinity, appointment_duration_check",
        "visit_type, REVIEW, appointment_visit_type_check",
        "status, DONE, appointment_status_check",
        "reason, dolor, appointment_reason_encrypted_check",
        "notes, avisar, appointment_notes_encrypted_check"
    })
    void invalidValuesAreRefused(String column, String value, String constraint) {
        assertRejected(
                CHECK_VIOLATION, constraint, insertSql(with(appointment("10:00", "11:00"), column, "'" + value + "'")));
    }

    @Test
    void anAppointmentLastsUpToTwelveHours() throws SQLException {
        insert(appointment("10:00", "22:00"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "visit_type",
                "status",
                "patient_id",
                "practitioner_role_id",
                "special_case",
                "starts_at",
                "ends_at"
            })
    void theMainColumnsAreMandatory(String column) {
        assertRejected(NOT_NULL_VIOLATION, null, insertSql(with(appointment("10:00", "11:00"), column, "NULL")));
    }

    /** Foreign keys are checked without Row Level Security: only the clinic in the key stops another clinic's id. */
    @Test
    void anAppointmentNeverPointsToAnotherClinicsRecords() {
        assertRejected(
                FOREIGN_KEY_VIOLATION,
                "appointment_patient_fkey",
                insertSql(with(appointment("10:00", "11:00"), "patient_id", quoted(PATIENT_B))));
        assertRejected(
                FOREIGN_KEY_VIOLATION,
                "appointment_practitioner_role_fkey",
                insertSql(with(appointment("10:00", "11:00"), "practitioner_role_id", quoted(PRACTITIONER_B))));
        assertRejected(
                FOREIGN_KEY_VIOLATION,
                "appointment_location_fkey",
                insertSql(with(appointment("10:00", "11:00"), "location_id", quoted(ROOM_B))));
    }

    @Test
    void twoClinicsMayUseTheSameTime() throws SQLException {
        insert(appointment("10:00", "11:00"));

        Map<String, String> other = appointment("10:00", "11:00");
        other.put("tenant_id", quoted(CLINIC_B));
        other.put("patient_id", quoted(PATIENT_B));
        other.put("practitioner_role_id", quoted(PRACTITIONER_B));
        other.put("location_id", quoted(ROOM_B));
        update(CLINIC_B, insertSql(other));
    }

    /** V032: without it, only the application would stop a request from giving two appointments. */
    @Test
    void aRequestGivesOneAppointmentInItsClinic() throws SQLException {
        insert(givenBy(KEY, appointment("10:00", "11:00")));

        assertRejected(
                UNIQUE_VIOLATION,
                "appointment_tenant_id_idempotency_key_idx",
                insertSql(givenBy(KEY, appointment("12:00", "13:00"))));
        Map<String, String> other = givenBy(KEY, appointment("10:00", "11:00"));
        other.put("tenant_id", quoted(CLINIC_B));
        other.put("patient_id", quoted(PATIENT_B));
        other.put("practitioner_role_id", quoted(PRACTITIONER_B));
        other.put("location_id", quoted(ROOM_B));
        update(CLINIC_B, insertSql(other));
        // Those from before V032 have no key, as many as there are.
        insert(appointment("14:00", "15:00"));
        insert(appointment("15:00", "16:00"));
    }

    @Test
    void theKeyAndItsFingerprintGoTogetherAndNeverChange() throws SQLException {
        for (String column : List.of("idempotency_key", "idempotency_fingerprint")) {
            assertRejected(
                    CHECK_VIOLATION,
                    "appointment_idempotency_check",
                    insertSql(with(givenBy(KEY, appointment("10:00", "11:00")), column, "NULL")));
        }
        assertRejected(
                CHECK_VIOLATION,
                "appointment_idempotency_fingerprint_check",
                insertSql(with(
                        givenBy(KEY, appointment("10:00", "11:00")), "idempotency_fingerprint", "'Texto legible'")));
        insert(givenBy(KEY, appointment("10:00", "11:00")));
        for (String column : List.of("idempotency_key", "idempotency_fingerprint")) {
            assertRejected(INSUFFICIENT_PRIVILEGE, null, "UPDATE appointment SET " + column + " = NULL");
        }
    }

    private static Map<String, String> givenBy(UUID key, Map<String, String> columns) {
        columns.put("idempotency_key", quoted(key));
        columns.put("idempotency_fingerprint", "'" + "0a".repeat(32) + "'");
        return columns;
    }

    @Test
    void anAppointmentIsNeverDeletedNorGivenToAnotherPatient() throws SQLException {
        insert(appointment("10:00", "11:00"));

        assertRejected(INSUFFICIENT_PRIVILEGE, null, "DELETE FROM appointment");
        for (String column : List.of("id", "tenant_id", "patient_id", "created_at", "created_by")) {
            assertRejected(INSUFFICIENT_PRIVILEGE, null, "UPDATE appointment SET " + column + " = " + column);
        }
    }

    private static void seedClinic(UUID clinic, UUID patient, List<UUID> practitioners, List<UUID> rooms)
            throws SQLException {
        update(
                clinic,
                "INSERT INTO patient (id, tenant_id, record_number, given_name, family_name, name_search, created_at,"
                        + " updated_at) VALUES (" + quoted(patient) + ", " + quoted(clinic)
                        + ", 1, 'Paciente', 'Prueba', 'paciente prueba', now(), now())");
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

    /** A valid appointment of clinic A: column to SQL literal, in UTC on an invented day. */
    private static Map<String, String> appointment(String start, String end) {
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("tenant_id", quoted(CLINIC_A));
        columns.put("patient_id", quoted(PATIENT));
        columns.put("practitioner_role_id", quoted(PRACTITIONER));
        columns.put("location_id", quoted(ROOM));
        columns.put("starts_at", at(start));
        columns.put("ends_at", at(end));
        columns.put("status", "'SCHEDULED'");
        columns.put("visit_type", "'CHECK_UP'");
        return columns;
    }

    /** {@code columns} marked as a special case by {@link #USER}, with an invented encrypted reason. */
    private static Map<String, String> specialCase(Map<String, String> columns) {
        columns.put("special_case", "true");
        columns.put("special_case_reason", "'v1:YWJj'");
        columns.put("special_case_marked_by", quoted(USER));
        columns.put("special_case_marked_at", "now()");
        return columns;
    }

    private static String historySql(UUID clinic, UUID appointment, String from, String to) {
        return "INSERT INTO appointment_status_history (id, tenant_id, appointment_id, from_status, to_status,"
                + " created_at, updated_at) VALUES (gen_random_uuid(), " + quoted(clinic) + ", " + quoted(appointment)
                + ", " + from + ", " + to + ", now(), now())";
    }

    private static Map<String, String> with(Map<String, String> columns, String column, String value) {
        columns.put(column, value);
        return columns;
    }

    private static UUID insert(Map<String, String> columns) throws SQLException {
        UUID id = UUID.randomUUID();
        update(CLINIC_A, insertSql(id, columns));
        return id;
    }

    private static String insertSql(Map<String, String> columns) {
        return insertSql(UUID.randomUUID(), columns);
    }

    private static String insertSql(UUID id, Map<String, String> columns) {
        return "INSERT INTO appointment (id, created_at, updated_at, " + String.join(", ", columns.keySet())
                + ") VALUES (" + quoted(id) + ", now(), now(), " + String.join(", ", columns.values()) + ")";
    }

    private static String at(String time) {
        return "'2030-03-04 " + time + "+00'";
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
