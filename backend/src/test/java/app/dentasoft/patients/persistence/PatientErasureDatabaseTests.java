package app.dentasoft.patients.persistence;

import static app.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static app.dentasoft.TestPostgresConfiguration.connectAsOwner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import app.dentasoft.tenancy.TenancyTestDatabase;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;

/**
 * What the database itself guarantees about blocking and destroying a patient (V030, ADR 0039), whatever the
 * application does: plain SQL as the application's role.
 */
@IntegrationTest
class PatientErasureDatabaseTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();

    private static final UUID USER = id(99);
    private static final UUID PATIENT = id(1);
    private static final UUID OTHER_PATIENT = id(2);
    private static final UUID GUARDIAN = id(3);
    private static final UUID OTHER_CONTACT = id(4);
    private static final UUID HISTORY = id(5);
    private static final UUID ALLERGY = id(6);
    private static final UUID TEXT = id(7);
    private static final UUID DOCUMENT = id(8);
    private static final UUID APPOINTMENT = id(9);
    private static final UUID PRACTITIONER = id(10);
    private static final UUID ROOM = id(11);
    private static final UUID ERASURE = id(12);
    private static final UUID HOLD = id(13);

    private static final String ENCRYPTED = "'v1:YWJj'";
    /** The patient's last care: the attended appointment of the fixture, later than its admission and records. */
    private static final String LAST_CARE = "'2010-03-01'";

    private static final String INSUFFICIENT_PRIVILEGE = "42501";
    private static final String NO_DATA_FOUND = "P0002";
    private static final String NOT_IN_PREREQUISITE_STATE = "55000";
    private static final String INTEGRITY_CONSTRAINT_VIOLATION = "23000";
    private static final String CHECK_VIOLATION = "23514";
    private static final String INVALID_PARAMETER_VALUE = "22023";

    private static final String REAPPLIED = "REAPPLIED";
    private static final String ALREADY_DONE = "ALREADY_DONE";
    private static final String LEGAL_HOLD = "LEGAL_HOLD";

    /** Every table that holds a row of the patient, children first. */
    private static final List<String> PATIENT_TABLES = List.of(
            "appointment_status_history",
            "appointment",
            "consent_record",
            "patient_contact",
            "medical_history_version",
            "medical_history",
            "allergy_version",
            "allergy",
            "document",
            "storage_orphan",
            "patient_status_change",
            "patient_legal_hold",
            "patient");

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        inClinic(CLINIC_A, """
                INSERT INTO clinic_settings (id, tenant_id, created_at, updated_at)
                VALUES ('%s', '%s', now(), now())""".formatted(id(50), CLINIC_A));
        inClinic(
                CLINIC_A,
                patient(PATIENT, 1),
                patient(OTHER_PATIENT, 2),
                contact(GUARDIAN, PATIENT),
                contact(OTHER_CONTACT, OTHER_PATIENT),
                """
                INSERT INTO medical_history (id, tenant_id, patient_id, conditions, created_at, updated_at)
                VALUES ('%s', '%s', '%s', %s, now(), now())""".formatted(HISTORY, CLINIC_A, PATIENT, ENCRYPTED),
                """
                INSERT INTO medical_history_version (id, tenant_id, medical_history_id, record_version, change,
                                                     conditions, created_at, updated_at)
                VALUES ('%s', '%s', '%s', 0, 'CREATED', %s, '2008-05-05T10:00:00Z', now())""".formatted(id(20), CLINIC_A, HISTORY, ENCRYPTED),
                """
                INSERT INTO allergy (id, tenant_id, patient_id, substance, severity, created_at, updated_at)
                VALUES ('%s', '%s', '%s', %s, 'MILD', now(), now())""".formatted(ALLERGY, CLINIC_A, PATIENT, ENCRYPTED),
                """
                INSERT INTO allergy_version (id, tenant_id, allergy_id, record_version, change, substance, severity,
                                             created_at, updated_at)
                VALUES ('%s', '%s', '%s', 0, 'CREATED', %s, 'MILD', '2008-05-05T10:00:00Z', now())""".formatted(id(21), CLINIC_A, ALLERGY, ENCRYPTED),
                """
                INSERT INTO consent_text (id, tenant_id, purpose, language, text_version, body, created_at, updated_at)
                VALUES ('%s', '%s', 'APPOINTMENT_REMINDERS', 'es', 1, 'Texto', now(), now())""".formatted(TEXT, CLINIC_A),
                """
                INSERT INTO consent_record (id, tenant_id, patient_id, purpose, channel, action, obtained_via,
                                            consent_text_id, representative_contact_id, representative_kind,
                                            created_at, updated_at)
                VALUES ('%s', '%s', '%s', 'APPOINTMENT_REMINDERS', 'EMAIL', 'GRANTED', 'IN_PERSON', '%s', '%s',
                        'GUARDIAN', now(), now())""".formatted(id(22), CLINIC_A, PATIENT, TEXT, GUARDIAN),
                """
                INSERT INTO document (id, tenant_id, patient_id, category, content_id, original_name, media_type,
                                      size_bytes, sha256, scan_status, scanned_at, created_at, updated_at)
                VALUES ('%s', '%s', '%s', 'REPORT', '%s', %s, 'application/pdf', 10, '%s', 'CLEAN', now(), now(),
                        now())""".formatted(DOCUMENT, CLINIC_A, PATIENT, id(23), ENCRYPTED, "a".repeat(64)),
                """
                INSERT INTO storage_orphan (id, tenant_id, storage_key, reason, created_at, updated_at)
                VALUES ('%s', '%s', '%s/patients/%s/%s', 'DOCUMENT_NOT_SAVED', now(), now())""".formatted(id(24), CLINIC_A, CLINIC_A, PATIENT, id(25)),
                """
                INSERT INTO storage_orphan (id, tenant_id, storage_key, reason, created_at, updated_at)
                VALUES ('%s', '%s', '%s/patients/%s/%s', 'DOCUMENT_NOT_SAVED', now(), now())""".formatted(id(26), CLINIC_A, CLINIC_A, OTHER_PATIENT, id(27)),
                """
                INSERT INTO practitioner_role (id, tenant_id, display_name, specialty, agenda_color, created_at,
                                               updated_at)
                VALUES ('%s', '%s', 'Dra. Pruebas', 'DENTAL_HYGIENE', '#1E88E5', now(), now())""".formatted(PRACTITIONER, CLINIC_A),
                """
                INSERT INTO location (id, tenant_id, name, created_at, updated_at)
                VALUES ('%s', '%s', 'Gabinete 1', now(), now())""".formatted(ROOM, CLINIC_A),
                """
                INSERT INTO appointment (id, tenant_id, patient_id, practitioner_role_id, location_id, starts_at,
                                         ends_at, status, visit_type, reason, created_at, updated_at)
                VALUES ('%s', '%s', '%s', '%s', '%s', '2010-03-01T10:00:00Z', '2010-03-01T11:00:00Z', 'FULFILLED',
                        'CHECK_UP', %s, now(), now())""".formatted(APPOINTMENT, CLINIC_A, PATIENT, PRACTITIONER, ROOM, ENCRYPTED),
                """
                INSERT INTO appointment_status_history (id, tenant_id, appointment_id, to_status, created_at,
                                                        updated_at)
                VALUES ('%s', '%s', '%s', 'FULFILLED', now(), now())""".formatted(id(28), CLINIC_A, APPOINTMENT),
                """
                INSERT INTO patient_legal_hold (id, tenant_id, patient_id, reason, note, released_at, released_by,
                                                created_at, updated_at)
                VALUES ('%s', '%s', '%s', 'CLAIM', %s, now(), '%s', now(), now())""".formatted(id(29), CLINIC_A, PATIENT, ENCRYPTED, USER));
    }

    @AfterEach
    void deleteData() throws SQLException {
        List<String> tables = new ArrayList<>(PATIENT_TABLES);
        tables.addAll(List.of("consent_text", "practitioner_role", "location", "patient_erasure", "clinic_settings"));
        TenancyTestDatabase.deleteClinicsAnd(tables);
    }

    @Test
    void destroysEveryRowOfThePatientAndKeepsOnlyTheRecord() throws SQLException {
        block(PATIENT);
        setBlockingMonths(1);
        int known = auditKnown();

        destroy(CLINIC_A, PATIENT);

        for (String table : PATIENT_TABLES) {
            assertThat(rowsOf(table, PATIENT)).as(table).isZero();
        }
        assertThat(rowsOf("patient", OTHER_PATIENT)).isOne();
        assertThat(rowsOf("patient_contact", OTHER_PATIENT)).isOne();
        assertThat(rowsOf("storage_orphan", OTHER_PATIENT)).isOne();
        assertThat(asOwner(
                        CLINIC_A,
                        "SELECT patient_id || ' ' || blocking_months || ' ' || destroyed_by || ' '"
                                + " || (destroyed_at IS NOT NULL) FROM patient_erasure"))
                .containsExactly(PATIENT + " 1 " + USER + " true");
        assertThat(auditAfter(known))
                .extracting(StoredEntry::actorType, StoredEntry::actorId, StoredEntry::action, StoredEntry::details)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(
                        "USER",
                        USER,
                        "DELETE",
                        "{\"erasure\": \"" + ERASURE + "\", \"subtype\": \"PATIENT_DESTROYED\", \"legalBasis\":"
                                + " \"RETENTION_EXPIRED\"}"));
    }

    @Test
    void anotherClinicCannotDestroyThePatient() throws SQLException {
        block(PATIENT);
        setBlockingMonths(1);

        assertRejected(NO_DATA_FOUND, CLINIC_B, "SELECT destroy_patient('" + PATIENT + "')");

        assertThat(rowsOf("patient", PATIENT)).isOne();
        assertThat(rowsOf("appointment", PATIENT)).isOne();
    }

    @Test
    void aPatientThatIsNotBlockedIsNotDestroyed() throws SQLException {
        setBlockingMonths(1);

        assertRejected(NO_DATA_FOUND, CLINIC_A, "SELECT destroy_patient('" + PATIENT + "')");

        assertThat(rowsOf("patient", PATIENT)).isOne();
    }

    @Test
    void nothingIsDestroyedBeforeTheBlockingPeriodEnds() throws SQLException {
        block(PATIENT);
        setBlockingMonths(3);

        assertRejected(NOT_IN_PREREQUISITE_STATE, CLINIC_A, "SELECT destroy_patient('" + PATIENT + "')");

        assertThat(rowsOf("patient", PATIENT)).isOne();
    }

    @Test
    void nothingIsDestroyedWhileTheClinicHasNoBlockingPeriod() throws SQLException {
        block(PATIENT);

        assertRejected(NOT_IN_PREREQUISITE_STATE, CLINIC_A, "SELECT destroy_patient('" + PATIENT + "')");

        assertThat(rowsOf("patient", PATIENT)).isOne();
    }

    @Test
    void anActiveLegalHoldStopsTheDestruction() throws SQLException {
        block(PATIENT);
        setBlockingMonths(1);
        inClinic(CLINIC_A, """
                INSERT INTO patient_legal_hold (id, tenant_id, patient_id, reason, note, created_at, updated_at)
                VALUES ('%s', '%s', '%s', 'JUDICIAL_PROCEEDING', %s, now(), now())""".formatted(HOLD, CLINIC_A, PATIENT, ENCRYPTED));

        assertRejected(NOT_IN_PREREQUISITE_STATE, CLINIC_A, "SELECT destroy_patient('" + PATIENT + "')");

        assertThat(rowsOf("patient", PATIENT)).isOne();
    }

    @Test
    void aDestructionNeedsAUser() throws SQLException {
        block(PATIENT);
        setBlockingMonths(1);

        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> {
                    try (Connection connection = connectAsApplication();
                            PreparedStatement tenant =
                                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)");
                            PreparedStatement destroy = connection.prepareStatement("SELECT destroy_patient(?)")) {
                        connection.setAutoCommit(false);
                        tenant.setString(1, CLINIC_A.toString());
                        tenant.execute();
                        destroy.setObject(1, PATIENT);
                        destroy.execute();
                    }
                })
                .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
    }

    /** Outside destroy_patient the application deletes nothing of a patient, and edits no insert-only row. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "appointment_status_history",
                "appointment",
                "consent_record",
                "patient_contact",
                "medical_history_version",
                "medical_history",
                "allergy_version",
                "allergy",
                "document",
                "storage_orphan",
                "patient_status_change",
                "patient_legal_hold",
                "patient",
                "patient_erasure"
            })
    void theApplicationCannotDeleteOutsideTheFunction(String table) {
        assertRejected(INSUFFICIENT_PRIVILEGE, CLINIC_A, "DELETE FROM " + table);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE patient_erasure SET destroyed_at = now()",
                "UPDATE consent_record SET action = 'REVOKED'",
                "UPDATE medical_history_version SET change = 'UPDATED'",
                "UPDATE allergy_version SET change = 'UPDATED'",
                "UPDATE patient_status_change SET reason = 'DUPLICATE'",
                "UPDATE appointment_status_history SET to_status = 'CANCELLED'",
                "UPDATE patient_legal_hold SET reason = 'CLAIM'",
                "TRUNCATE patient_erasure"
            })
    void theApplicationCannotEditInsertOnlyRows(String sql) {
        assertRejected(INSUFFICIENT_PRIVILEGE, CLINIC_A, sql);
    }

    @Test
    void theFunctionRunsAsTheOwnerWithAFixedSearchPath() throws SQLException {
        assertThat(asOwner(
                        CLINIC_A,
                        "SELECT prosecdef || ' ' || pg_get_userbyid(proowner) || ' ' || array_to_string(proconfig, ',')"
                                + " FROM pg_proc WHERE oid = 'destroy_patient(uuid)'::regprocedure"))
                .containsExactly("true dentasoft_owner search_path=pg_catalog, pg_temp");
    }

    /**
     * After a restore, the records of the storage destroy again what the copy brought back (V030, M04-T08): here the
     * copy was made after the patient was blocked, so it has the patient and its open record.
     */
    @Test
    void reappliedDestructionDeletesTheRowsOfAPatientBlockedInTheRestoredCopy() throws SQLException {
        block(PATIENT);
        int known = auditKnown();

        assertThat(reapply(recordOfTheBlock(PATIENT))).isEqualTo(REAPPLIED);

        assertOnlyTheRecordOfThePatientIsLeft();
        assertThat(asOwner(
                        CLINIC_A,
                        "SELECT blocking_months || ' ' || destroyed_by || ' ' || (destroyed_at IS NOT NULL)"
                                + " FROM patient_erasure WHERE patient_id = '" + PATIENT + "'"))
                .containsExactly("1 " + id(97) + " true");
        assertThat(auditAfter(known))
                .extracting(StoredEntry::actorType, StoredEntry::actorId, StoredEntry::action, StoredEntry::details)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(
                        "SYSTEM",
                        null,
                        "DELETE",
                        "{\"erasure\": \"" + ERASURE + "\", \"subtype\": \"PATIENT_DESTRUCTION_REAPPLIED\","
                                + " \"legalBasis\": \"RETENTION_EXPIRED\"}"));
    }

    /** A copy made before the block has the patient, in use, and no record: the record is stored as destroyed. */
    @Test
    void reappliedDestructionAlsoDestroysAPatientThatWasNotBlockedYetInTheRestoredCopy() throws SQLException {
        assertThat(reapply(destructionRecord(CLINIC_A, PATIENT))).isEqualTo(REAPPLIED);

        assertOnlyTheRecordOfThePatientIsLeft();
        assertThat(asOwner(
                        CLINIC_A,
                        "SELECT id || ' ' || last_care_date || ' ' || retention_years || ' ' || eligible_from || ' '"
                                + " || blocked_by || ' ' || blocking_months || ' ' || destroyed_by"
                                + " FROM patient_erasure WHERE patient_id = '" + PATIENT + "'"))
                .containsExactly(ERASURE + " 2010-03-01 15 2025-03-01 " + USER + " 1 " + id(97));
        assertThat(asOwner(
                        CLINIC_A,
                        "SELECT (blocked_at = '2026-10-01T09:00:00Z') || ' ' || (destroyed_at = '2026-12-01T09:00:00Z')"
                                + " FROM patient_erasure WHERE patient_id = '" + PATIENT + "'"))
                .containsExactly("true true");
    }

    @Test
    void reappliedDestructionIsIdempotent() throws SQLException {
        block(PATIENT);
        String record = recordOfTheBlock(PATIENT);
        int known = auditKnown();

        assertThat(reapply(record)).isEqualTo(REAPPLIED);
        assertThat(reapply(record)).isEqualTo(ALREADY_DONE);

        assertOnlyTheRecordOfThePatientIsLeft();
        assertThat(auditAfter(known)).hasSize(1);
    }

    /** What destroy_patient already destroyed is not touched again, nor entered twice in the audit log. */
    @Test
    void reappliedDestructionLeavesAnAlreadyDestroyedPatientAlone() throws SQLException {
        block(PATIENT);
        setBlockingMonths(1);
        destroy(CLINIC_A, PATIENT);
        int known = auditKnown();

        assertThat(reapply(recordOfTheBlock(PATIENT))).isEqualTo(ALREADY_DONE);

        assertThat(asOwner(CLINIC_A, "SELECT destroyed_by FROM patient_erasure WHERE patient_id = '" + PATIENT + "'"))
                .containsExactly(USER.toString());
        assertThat(auditAfter(known)).isEmpty();
    }

    /** The record's clinic is the only one it can touch: another clinic's patient with the same id stays. */
    @Test
    void reappliedDestructionOnlyTouchesTheClinicOfItsRecord() throws SQLException {
        block(PATIENT);

        assertThat(reapply(destructionRecord(id(96), CLINIC_B, PATIENT))).isEqualTo(REAPPLIED);

        assertThat(rowsOf("patient", PATIENT)).isOne();
        assertThat(rowsOf("appointment", PATIENT)).isOne();
        assertThat(rowsOf("patient", OTHER_PATIENT)).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"erasureId", "clinicId", "patientId", "legalBasis", "blockingMonths", "destroyedBy"})
    void anIncompleteRecordIsRefused(String field) throws SQLException {
        String record = destructionRecord(CLINIC_A, PATIENT)
                .replaceAll("\"" + field + "\":(\"[^\"]*\"|[0-9]+)", "\"" + field + "\":null");

        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> reapply(CLINIC_A, ERASURE, PATIENT, record))
                .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(INVALID_PARAMETER_VALUE));
        assertThat(rowsOf("patient", PATIENT)).isOne();
    }

    /**
     * The script reads the clinic and erasure from the object's key and the patient from the record, and deletes that
     * patient's objects: the database must read the same ones, or a record with repeated keys could destroy one
     * patient's rows and another's files.
     */
    @Test
    void aRecordThatDoesNotMatchWhatTheScriptReadIsRefused() throws SQLException {
        String record = destructionRecord(CLINIC_A, PATIENT);

        for (UUID[] read :
                List.of(new UUID[] {CLINIC_B, ERASURE, PATIENT}, new UUID[] {CLINIC_A, id(96), PATIENT}, new UUID[] {
                    CLINIC_A, ERASURE, OTHER_PATIENT
                })) {
            assertThatExceptionOfType(PSQLException.class)
                    .isThrownBy(() -> reapply(read[0], read[1], read[2], record))
                    .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(INVALID_PARAMETER_VALUE));
        }
        // jsonb keeps the last of repeated keys; the script, the first.
        String repeated = record.replace("{\"erasureId\"", "{\"patientId\":\"" + OTHER_PATIENT + "\",\"erasureId\"");
        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> reapply(CLINIC_A, ERASURE, OTHER_PATIENT, repeated))
                .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(INVALID_PARAMETER_VALUE));

        assertThat(rowsOf("patient", PATIENT)).isOne();
        assertThat(rowsOf("patient", OTHER_PATIENT)).isOne();
    }

    /**
     * Whoever can write in the bucket can write a record: its dates must still be those of a destruction
     * destroy_patient would have made, or nothing is destroyed.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                // Fewer than 15 years of retention.
                "\"retentionYears\":15,\"eligibleFrom\":\"2025-03-01\"|\"retentionYears\":14,\"eligibleFrom\":\"2024-03-01\"",
                // Eligible before the end of its retention.
                "\"eligibleFrom\":\"2025-03-01\"|\"eligibleFrom\":\"2024-03-01\"",
                // Blocked before it was eligible.
                "\"blockedAt\":\"2026-10-01T09:00:00Z\"|\"blockedAt\":\"2025-02-01T09:00:00Z\"",
                // Destroyed before the end of its blocking period.
                "\"blockingMonths\":1|\"blockingMonths\":3",
                // Destroyed in the future.
                "\"destroyedAt\":\"2026-12-01T09:00:00Z\"|\"destroyedAt\":\"2999-12-01T09:00:00Z\"",
                // Not a legal basis the backend writes.
                "\"legalBasis\":\"RETENTION_EXPIRED\"|\"legalBasis\":\"OTHER\"",
            })
    void aRecordWhoseDatesDestroyPatientWouldNotHaveMadeIsRefused(String change) throws SQLException {
        String[] parts = change.split("\\|");
        String record = destructionRecord(CLINIC_A, PATIENT);
        assertThat(record).contains(parts[0]);

        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> reapply(record.replace(parts[0], parts[1])))
                .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(INVALID_PARAMETER_VALUE));
        assertThat(rowsOf("patient", PATIENT)).isOne();
    }

    /** When and by whom the patient was blocked are the copy's: a record that says otherwise is refused. */
    @Test
    void aRecordThatDisagreesWithWhenThePatientWasBlockedIsRefused() throws SQLException {
        block(PATIENT);
        String record = recordOfTheBlock(PATIENT);
        String otherUser = record.replace("\"blockedBy\":\"" + USER + "\"", "\"blockedBy\":\"" + id(98) + "\"");
        String otherTime = destructionRecord(CLINIC_A, PATIENT);

        for (String wrong : List.of(otherUser, otherTime)) {
            assertThat(wrong).isNotEqualTo(record);
            assertThatExceptionOfType(PSQLException.class)
                    .isThrownBy(() -> reapply(wrong))
                    .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(INTEGRITY_CONSTRAINT_VIOLATION));
        }
        assertThat(rowsOf("patient", PATIENT)).isOne();
    }

    /**
     * A copy made before the block has no record of it: the record's last care must not be older than what the copy
     * shows, so a forged record cannot destroy a patient the clinic has seen since.
     */
    @Test
    void aRecordOlderThanTheCareTheCopyShowsIsRefused() throws SQLException {
        asOwner(
                CLINIC_A,
                "UPDATE patient SET created_at = '2012-01-01T10:00:00Z' WHERE id = '" + PATIENT + "' RETURNING id");

        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> reapply(destructionRecord(CLINIC_A, PATIENT)))
                .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(INTEGRITY_CONSTRAINT_VIOLATION));
        assertThat(rowsOf("patient", PATIENT)).isOne();
    }

    /**
     * The clinic may have lowered its retention period after the copy was taken (never below 15 years): the record
     * keeps the years in force when the patient was blocked, so it is still reapplied.
     */
    @Test
    void aRecordWithTheYearsTheClinicSetAfterTheCopyIsReapplied() throws SQLException {
        inClinic(CLINIC_A, "UPDATE clinic_settings SET retention_years = 20");

        assertThat(reapply(destructionRecord(CLINIC_A, PATIENT))).isEqualTo(REAPPLIED);

        assertThat(rowsOf("patient", PATIENT)).isZero();
    }

    /**
     * The clinic may have changed its time zone after the copy was taken: the same care can fall up to two days later
     * in the copy's zone (from UTC-12 to UTC+14), and the record is still reapplied. The record says 2010-03-01: a
     * care at 2010-03-02T12:00Z is 2010-03-03 in Pacific/Kiritimati (UTC+14).
     */
    @Test
    void aRecordWhoseLastCareIsTwoDaysEarlierInTheCopysZoneIsReapplied() throws SQLException {
        careInKiritimati("2010-03-02T12:00:00Z");

        assertThat(reapply(destructionRecord(CLINIC_A, PATIENT))).isEqualTo(REAPPLIED);

        assertThat(rowsOf("patient", PATIENT)).isZero();
    }

    /** Three days is no change of zone: 2010-03-03T12:00Z is 2010-03-04 in Pacific/Kiritimati. */
    @Test
    void aRecordWhoseLastCareIsThreeDaysEarlierInTheCopysZoneIsRefused() throws SQLException {
        careInKiritimati("2010-03-03T12:00:00Z");

        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> reapply(destructionRecord(CLINIC_A, PATIENT)))
                .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(INTEGRITY_CONSTRAINT_VIOLATION));
        assertThat(rowsOf("patient", PATIENT)).isOne();
    }

    private static void careInKiritimati(String care) throws SQLException {
        asOwner(
                CLINIC_A,
                "UPDATE clinic SET timezone = 'Pacific/Kiritimati' WHERE id = '" + CLINIC_A + "' RETURNING id");
        asOwner(CLINIC_A, "UPDATE patient SET created_at = '" + care + "' WHERE id = '" + PATIENT + "' RETURNING id");
    }

    /** A copy made after the block has the record of the block: the storage's must say the same. */
    @Test
    void aRecordThatDisagreesWithTheBlockOfTheRestoredCopyIsRefused() throws SQLException {
        block(PATIENT);
        String record = destructionRecord(CLINIC_A, PATIENT)
                .replace("\"lastCareDate\":\"2010-03-01\"", "\"lastCareDate\":\"2009-03-01\"")
                .replace("\"eligibleFrom\":\"2025-03-01\"", "\"eligibleFrom\":\"2024-03-01\"");

        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> reapply(record))
                .satisfies(error -> assertThat(error.getSQLState()).isEqualTo(INTEGRITY_CONSTRAINT_VIOLATION));
        assertThat(rowsOf("patient", PATIENT)).isOne();
    }

    /**
     * A patient under an active legal hold in the restored copy is left alone and reported: the operator checks it
     * with the clinic before anything is destroyed.
     */
    @Test
    void aPatientUnderAnActiveLegalHoldIsNotDestroyedAgain() throws SQLException {
        block(PATIENT);
        inClinic(CLINIC_A, """
                INSERT INTO patient_legal_hold (id, tenant_id, patient_id, reason, note, created_at, updated_at)
                VALUES ('%s', '%s', '%s', 'CLAIM', %s, now(), now())""".formatted(HOLD, CLINIC_A, PATIENT, ENCRYPTED));
        int known = auditKnown();

        assertThat(reapply(recordOfTheBlock(PATIENT))).isEqualTo(LEGAL_HOLD);

        assertThat(rowsOf("patient", PATIENT)).isOne();
        assertThat(rowsOf("appointment", PATIENT)).isOne();
        assertThat(asOwner(CLINIC_A, "SELECT (destroyed_at IS NULL)::text FROM patient_erasure"))
                .containsExactly("true");
        assertThat(auditAfter(known)).isEmpty();
    }

    /** Only the owner runs them: the application cannot destroy a patient but through destroy_patient. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT reapply_patient_destruction('%1$s', '%1$s', '%2$s', '{}'::jsonb)",
                "SELECT delete_patient_rows('%1$s', '%2$s')",
            })
    void theApplicationCannotRunTheOwnersFunctions(String sql) throws SQLException {
        assertRejected(INSUFFICIENT_PRIVILEGE, CLINIC_A, sql.formatted(CLINIC_A, PATIENT));

        assertThat(rowsOf("patient", PATIENT)).isOne();
        assertThat(asOwner(
                        CLINIC_A,
                        "SELECT has_function_privilege('dentasoft_app', 'destroy_patient(uuid)', 'EXECUTE')::text"))
                .containsExactly("true");
        assertThat(asOwner(
                        CLINIC_A,
                        "SELECT has_function_privilege('dentasoft_app', 'reapply_patient_destruction(uuid, uuid, uuid, jsonb)',"
                                + " 'EXECUTE')::text || has_function_privilege('dentasoft_app',"
                                + " 'delete_patient_rows(uuid, uuid)', 'EXECUTE')::text"))
                .containsExactly("falsefalse");
    }

    /** The helper only the owner and destroy_patient run has a fixed search_path too, and runs as its caller. */
    @Test
    void theOwnersFunctionsHaveAFixedSearchPath() throws SQLException {
        assertThat(asOwner(
                        CLINIC_A,
                        "SELECT string_agg(proname || ' ' || prosecdef || ' ' || pg_get_userbyid(proowner) || ' '"
                                + " || array_to_string(proconfig, ','), '; ' ORDER BY proname) FROM pg_proc"
                                + " WHERE proname IN ('delete_patient_rows', 'reapply_patient_destruction')"))
                .containsExactly("delete_patient_rows false dentasoft_owner search_path=pg_catalog, pg_temp;"
                        + " reapply_patient_destruction false dentasoft_owner search_path=pg_catalog, pg_temp");
    }

    @Test
    void aBlockedPatientNeverChangesAgain() throws SQLException {
        block(PATIENT);

        assertRejected(
                INTEGRITY_CONSTRAINT_VIOLATION,
                CLINIC_A,
                "UPDATE patient SET given_name = 'Otro' WHERE id = '" + PATIENT + "'");
        assertRejected(
                INTEGRITY_CONSTRAINT_VIOLATION,
                CLINIC_A,
                "UPDATE patient SET blocked_at = NULL, deleted_at = NULL, version = 2 WHERE id = '" + PATIENT + "'");
    }

    @Test
    void aPatientIsNotBlockedWithoutItsRecord() {
        assertRejected(
                INTEGRITY_CONSTRAINT_VIOLATION,
                CLINIC_A,
                deactivation(PATIENT),
                "UPDATE patient SET deleted_at = now(), blocked_at = now(), version = 1 WHERE id = '" + PATIENT + "'");
    }

    /** The database works the dates out again: a wrong last care, a short period or an early day are refused. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "'2009-01-01', 15, '2024-01-01'",
                "'2010-03-01', 15, '2020-01-01'",
                "'2010-03-01', 4, '2014-03-01'",
                "'2010-03-01', 10, '2020-03-01'",
                "'2010-03-01', 20, '2030-03-01'"
            })
    void aPatientIsNotBlockedBeforeItsRetentionExpires(String dates) {
        assertRejected(CHECK_VIOLATION, CLINIC_A, erasure(PATIENT, dates));
    }

    @Test
    void aPatientIsNotBlockedWithAShorterPeriodThanTheClinics() throws SQLException {
        inClinic(CLINIC_A, "UPDATE clinic_settings SET retention_years = 20");

        assertRejected(CHECK_VIOLATION, CLINIC_A, erasure(PATIENT, LAST_CARE + ", 15, '2025-03-01'"));
    }

    /** When and by whom are the database's: the transaction's time and user, whatever the application sends. */
    @Test
    void theRecordTakesTheTransactionsTimeAndUser() throws SQLException {
        inClinic(
                CLINIC_A,
                erasure(PATIENT, LAST_CARE + ", 15, '2025-03-01'")
                        .replace("'" + USER + "', now(), now())", "'" + id(98) + "', now(), now())"));

        assertThat(asOwner(
                        CLINIC_A,
                        "SELECT (blocked_at > now() - interval '1 minute') || ' ' || blocked_by FROM patient_erasure"))
                .containsExactly("true " + USER);
    }

    /**
     * The application cannot record a destruction that did not happen: whatever it sends as destroyed is dropped, so
     * only destroy_patient completes the record.
     */
    @Test
    void theApplicationCannotRecordADestruction() throws SQLException {
        inClinic(
                CLINIC_A,
                erasure(PATIENT, LAST_CARE + ", 15, '2025-03-01'")
                        .replace(
                                "created_at, updated_at)",
                                "destroyed_at, destroyed_by, blocking_months, created_at," + " updated_at)")
                        .replace("now(), now())", "now(), '" + USER + "', 1, now(), now())"));

        assertThat(asOwner(
                        CLINIC_A,
                        "SELECT (destroyed_at IS NULL AND destroyed_by IS NULL AND blocking_months IS NULL)::text"
                                + " FROM patient_erasure"))
                .containsExactly("true");
    }

    @Test
    void aPatientWithAnActiveLegalHoldIsNotBlocked() throws SQLException {
        inClinic(CLINIC_A, """
                INSERT INTO patient_legal_hold (id, tenant_id, patient_id, reason, note, created_at, updated_at)
                VALUES ('%s', '%s', '%s', 'AUTHORITY_REQUEST', %s, now(), now())""".formatted(HOLD, CLINIC_A, PATIENT, ENCRYPTED));

        assertRejected(INTEGRITY_CONSTRAINT_VIOLATION, CLINIC_A, blocking(PATIENT));
    }

    /** Blocks {@code patient} as the application does, then moves the block two months back, as the owner. */
    private void block(UUID patient) throws SQLException {
        inClinic(CLINIC_A, blocking(patient));
        asOwner(
                CLINIC_A,
                "UPDATE patient_erasure SET blocked_at = blocked_at - interval '2 months' WHERE patient_id = '"
                        + patient + "' RETURNING id");
    }

    /** How many audit entries are about {@link #PATIENT} now: the log is append-only, so it outlives every test. */
    private static int auditKnown() throws SQLException {
        return AuditLogDatabase.entries(CLINIC_A, PATIENT).size();
    }

    /** The audit entries about {@link #PATIENT} written after {@code known} existed. */
    private static List<StoredEntry> auditAfter(int known) throws SQLException {
        List<StoredEntry> all = AuditLogDatabase.entries(CLINIC_A, PATIENT);
        return all.subList(known, all.size());
    }

    /** What the storage keeps of a destruction: the record {@code PatientStorage} writes, with these values. */
    private static String destructionRecord(UUID clinic, UUID patient) {
        return destructionRecord(ERASURE, clinic, patient);
    }

    private static String destructionRecord(UUID erasure, UUID clinic, UUID patient) {
        return """
                {"erasureId":"%s","clinicId":"%s","patientId":"%s","legalBasis":"RETENTION_EXPIRED",\
                "lastCareDate":"2010-03-01","retentionYears":15,"eligibleFrom":"2025-03-01",\
                "blockedAt":"2026-10-01T09:00:00Z","blockedBy":"%s","blockingMonths":1,\
                "destroyedAt":"2026-12-01T09:00:00Z","destroyedBy":"%s"}""".formatted(erasure, clinic, patient, USER, id(97));
    }

    /** The record destroy_patient would write for the block the database has: its time, and destroyed a month later. */
    private static String recordOfTheBlock(UUID patient) throws SQLException {
        List<String> times = asOwner(
                CLINIC_A,
                "SELECT to_json(blocked_at)::text || ' ' || to_json(blocked_at + interval '1 month')::text"
                        + " FROM patient_erasure WHERE patient_id = '" + patient + "'");
        assertThat(times).hasSize(1);
        String[] blockedAndDestroyed = times.getFirst().split(" ");
        return destructionRecord(CLINIC_A, patient)
                .replace("\"2026-10-01T09:00:00Z\"", blockedAndDestroyed[0])
                .replace("\"2026-12-01T09:00:00Z\"", blockedAndDestroyed[1]);
    }

    /**
     * reapply_patient_destruction as the owner, as the operator runs it: without a clinic, the record has it, and the
     * script passes the clinic and erasure of the object's key and the patient it read.
     */
    private static String reapply(String record) throws SQLException {
        return reapply(
                UUID.fromString(JsonPath.read(record, "$.clinicId")),
                UUID.fromString(JsonPath.read(record, "$.erasureId")),
                UUID.fromString(JsonPath.read(record, "$.patientId")),
                record);
    }

    private static String reapply(UUID clinic, UUID erasure, UUID patient, String record) throws SQLException {
        try (Connection connection = connectAsOwner();
                PreparedStatement statement =
                        connection.prepareStatement("SELECT reapply_patient_destruction(?, ?, ?, ?::jsonb)")) {
            statement.setObject(1, clinic);
            statement.setObject(2, erasure);
            statement.setObject(3, patient);
            statement.setString(4, record);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getString(1);
            }
        }
    }

    /** Every table of the patient is empty and only the record of the erasure stays; the other patient is intact. */
    private static void assertOnlyTheRecordOfThePatientIsLeft() throws SQLException {
        for (String table : PATIENT_TABLES) {
            assertThat(rowsOf(table, PATIENT)).as(table).isZero();
        }
        assertThat(rowsOf("patient", OTHER_PATIENT)).isOne();
        assertThat(rowsOf("patient_contact", OTHER_PATIENT)).isOne();
        assertThat(rowsOf("storage_orphan", OTHER_PATIENT)).isOne();
        assertThat(asOwner(CLINIC_A, "SELECT count(*)::text FROM patient_erasure WHERE patient_id = '" + PATIENT + "'"))
                .containsExactly("1");
    }

    private static String[] blocking(UUID patient) {
        return new String[] {
            erasure(patient, LAST_CARE + ", 15, '2025-03-01'"),
            deactivation(patient),
            "UPDATE patient SET deleted_at = now(), blocked_at = '2000-01-01', version = 1 WHERE id = '" + patient + "'"
        };
    }

    /** @param dates the last care, the years and the day the period ends, as SQL */
    private static String erasure(UUID patient, String dates) {
        return """
                INSERT INTO patient_erasure (id, tenant_id, patient_id, legal_basis, last_care_date, retention_years,
                                             eligible_from, blocked_at, blocked_by, created_at, updated_at)
                VALUES ('%s', '%s', '%s', 'RETENTION_EXPIRED', %s, '2000-01-01', '%s', now(), now())""".formatted(ERASURE, CLINIC_A, patient, dates, USER);
    }

    private static String deactivation(UUID patient) {
        return """
                INSERT INTO patient_status_change (id, tenant_id, patient_id, action, reason, patient_version,
                                                   created_at, updated_at)
                VALUES ('%s', '%s', '%s', 'DEACTIVATED', 'RETENTION_EXPIRED', 1, now(), now())""".formatted(id(30), CLINIC_A, patient);
    }

    private void setBlockingMonths(int months) throws SQLException {
        inClinic(CLINIC_A, "UPDATE clinic_settings SET erasure_blocking_months = " + months);
    }

    private static String patient(UUID id, int recordNumber) {
        return """
                INSERT INTO patient (id, tenant_id, record_number, given_name, family_name, name_search,
                                     national_id, national_id_hash, created_at, updated_at)
                VALUES ('%s', '%s', %d, 'Paciente', 'Prueba', 'paciente prueba', %s, '%s', '2005-01-01T10:00:00Z',
                        now())""".formatted(
                        id,
                        CLINIC_A,
                        recordNumber,
                        ENCRYPTED,
                        Integer.toString(recordNumber).repeat(64));
    }

    private static String contact(UUID id, UUID patient) {
        return """
                INSERT INTO patient_contact (id, tenant_id, patient_id, kind, name, created_at, updated_at)
                VALUES ('%s', '%s', '%s', 'GUARDIAN', 'Tutora Prueba', now(), now())""".formatted(id, CLINIC_A, patient);
    }

    private static void destroy(UUID clinic, UUID patient) throws SQLException {
        inClinic(clinic, "SELECT destroy_patient('" + patient + "')");
    }

    /** The rows of {@code table} about {@code patient} in clinic A, as the owner. */
    private static int rowsOf(String table, UUID patient) throws SQLException {
        String where = switch (table) {
            case "patient" -> "id = '%s'";
            case "appointment_status_history" ->
                "appointment_id IN (SELECT id FROM appointment WHERE patient_id = '%s')" + " OR id = '" + id(28) + "'";
            case "medical_history_version" -> "medical_history_id = '" + HISTORY + "' AND '%s' IS NOT NULL";
            case "allergy_version" -> "allergy_id = '" + ALLERGY + "' AND '%s' IS NOT NULL";
            case "storage_orphan" -> "storage_key LIKE '%%/patients/%s/%%'";
            default -> "patient_id = '%s'";
        };
        return Integer.parseInt(
                asOwner(CLINIC_A, "SELECT count(*)::text FROM " + table + " WHERE " + where.formatted(patient))
                        .getFirst());
    }

    private static List<String> asOwner(UUID clinic, String sql) throws SQLException {
        try (Connection connection = connectAsOwner()) {
            try (PreparedStatement statement =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
                statement.setString(1, clinic.toString());
                statement.execute();
            }
            try (Statement statement = connection.createStatement();
                    ResultSet result = statement.executeQuery(sql)) {
                List<String> rows = new ArrayList<>();
                while (result.next()) {
                    rows.add(result.getString(1));
                }
                return rows;
            }
        }
    }

    private static void assertRejected(String sqlState, UUID clinic, String... statements) {
        assertThatExceptionOfType(PSQLException.class)
                .isThrownBy(() -> inClinic(clinic, statements))
                .satisfies(error -> assertThat(error.getSQLState())
                        .as(String.join("; ", statements))
                        .isEqualTo(sqlState));
    }

    /** One transaction of the application in {@code clinic}, as {@link #USER}, committed at the end. */
    private static void inClinic(UUID clinic, String... statements) throws SQLException {
        try (Connection connection = connectAsApplication()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT set_config('app.tenant_id', ?, true), set_config('app.user_id', ?, true)")) {
                statement.setString(1, clinic.toString());
                statement.setString(2, USER.toString());
                statement.execute();
            }
            try (Statement statement = connection.createStatement()) {
                for (String sql : statements) {
                    statement.execute(sql);
                }
            }
            connection.commit();
        }
    }

    private static UUID id(int n) {
        return UUID.fromString("5f0c2b1e-0000-4000-8000-0000000b%04d".formatted(n));
    }
}
