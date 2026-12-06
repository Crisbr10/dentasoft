package es.crisbr.dentasoft.patients.persistence;

import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.patients.ConsentMethod;
import es.crisbr.dentasoft.patients.ContactChannel;
import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.patients.PatientContactKind;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The database keeps the consents and their evidence whole (V020, ADR 0028), whatever the application does: the
 * records and the legal texts are never changed nor deleted, a grant names a text of the same clinic and purpose, and
 * a representative is a guardian of the same clinic and patient.
 */
@IntegrationTest
class ConsentTablesTests {

    private static final UUID CLINIC = TestData.CLINIC_A.id();
    private static final UUID OTHER_CLINIC = TestData.CLINIC_B.id();

    @Autowired
    private PatientRepository patients;

    @Autowired
    private PatientContactRepository contacts;

    @Autowired
    private ConsentTextRepository texts;

    @Autowired
    private ConsentRecordRepository records;

    @Autowired
    private NationalIds nationalIds;

    @Autowired
    private TransactionTemplate transaction;

    private UUID patient;
    private UUID otherPatient;
    private UUID remindersText;
    private UUID marketingText;
    private UUID otherClinicsText;
    private UUID guardian;
    private UUID relative;
    private UUID otherPatientsGuardian;
    private UUID record;

    @BeforeEach
    void storeRows() throws SQLException {
        TenancyTestDatabase.insertClinics();
        TenantContext.runAs(
                CLINIC,
                () -> transaction.executeWithoutResult(status -> {
                    patient = patients.save(PatientTestData.patient(0, nationalIds))
                            .getId();
                    otherPatient = patients.save(PatientTestData.patient(1, nationalIds))
                            .getId();
                    remindersText = texts.save(text(ContactPurpose.APPOINTMENT_REMINDERS))
                            .getId();
                    marketingText = texts.save(text(ContactPurpose.MARKETING)).getId();
                    guardian = contacts.save(contact(patient, PatientContactKind.GUARDIAN))
                            .getId();
                    relative = contacts.save(contact(patient, PatientContactKind.FAMILY))
                            .getId();
                    otherPatientsGuardian = contacts.save(contact(otherPatient, PatientContactKind.GUARDIAN))
                            .getId();
                    record = records.save(ConsentRecord.grant(
                                    patient,
                                    ContactPurpose.APPOINTMENT_REMINDERS,
                                    ContactChannel.EMAIL,
                                    ConsentMethod.IN_PERSON,
                                    remindersText,
                                    guardian,
                                    null))
                            .getId();
                }));
        TenantContext.runAs(
                OTHER_CLINIC,
                () -> transaction.executeWithoutResult(status -> otherClinicsText =
                        texts.save(text(ContactPurpose.APPOINTMENT_REMINDERS)).getId()));
    }

    @AfterEach
    void deleteClinics() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("consent_record", "consent_text", "patient_contact", "patient"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE consent_record SET action = 'REVOKED' WHERE id = ?",
                "UPDATE consent_record SET obtained_via = 'PAPER' WHERE id = ?",
                "DELETE FROM consent_record WHERE id = ?",
                "UPDATE consent_text SET body = 'Otro texto' WHERE id = ?",
                "DELETE FROM consent_text WHERE id = ?"
            })
    void recordsAndTextsAreNeverChangedNorDeleted(String statement) throws SQLException {
        UUID id = statement.contains("consent_record") ? record : remindersText;

        SQLException refused = catchThrowableOfType(SQLException.class, () -> executeAsApplication(statement, id));

        assertThat(refused.getSQLState()).as("insufficient privilege").isEqualTo("42501");
    }

    /**
     * The order decides whether a grant or a revocation is the current state, so only the database assigns it: the
     * application cannot choose it, not even with {@code OVERRIDING SYSTEM VALUE} (only a missing privilege stops
     * that), nor change it afterwards. 428C9: PostgreSQL refuses a value for a {@code GENERATED ALWAYS} column.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    INSERT INTO consent_record (%s, sequence_number) SELECT %s, 999 FROM consent_record WHERE id = ? | 428C9
                    INSERT INTO consent_record (%s, sequence_number) OVERRIDING SYSTEM VALUE SELECT %s, 999 FROM consent_record WHERE id = ? | 42501
                    INSERT INTO consent_record (%s, sequence_number) OVERRIDING USER VALUE SELECT %s, 999 FROM consent_record WHERE id = ? | 42501
                    UPDATE consent_record SET sequence_number = 999 WHERE id = ? | 428C9
                    """)
    void theApplicationNeverWritesTheOrderOfARecord(String statement, String refusal) throws SQLException {
        // The inserts copy the stored record, with a new id and a chosen order.
        String sql = statement.formatted(
                "id, tenant_id, patient_id, purpose, channel, action, obtained_via, consent_text_id,"
                        + " representative_contact_id, representative_kind, created_at, updated_at",
                "gen_random_uuid(), tenant_id, patient_id, purpose, channel, action, obtained_via, consent_text_id,"
                        + " representative_contact_id, representative_kind, now(), now()");

        SQLException refused = catchThrowableOfType(SQLException.class, () -> executeAsApplication(sql, record));

        assertThat((Throwable) refused)
                .as("writing sequence_number as the application")
                .isNotNull();
        assertThat(refused.getSQLState()).isEqualTo(refusal);
        assertThat(storedOrder())
                .as("order of the patient's records")
                .hasSize(1)
                .doesNotContain(999L);
    }

    @Test
    void theDatabaseNumbersEachRecordInTheOrderItIsInserted() throws SQLException {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        insertGrant(first, ContactPurpose.APPOINTMENT_REMINDERS, remindersText, null);
        insertGrant(second, ContactPurpose.APPOINTMENT_REMINDERS, remindersText, null);

        assertThat(sequenceNumberOf(first)).isGreaterThan(sequenceNumberOf(record));
        assertThat(sequenceNumberOf(second)).isGreaterThan(sequenceNumberOf(first));
    }

    /** A column added later must be granted to the application too, or recording a consent fails at run time. */
    @Test
    void theApplicationInsertsEveryColumnButTheOrder() throws SQLException {
        List<String> notInsertable = new ArrayList<>();
        try (Connection connection = connectAsApplication();
                PreparedStatement columns = connection.prepareStatement("""
                        SELECT attname FROM pg_attribute
                        WHERE attrelid = 'consent_record'::regclass AND attnum > 0 AND NOT attisdropped
                          AND NOT has_column_privilege('dentasoft_app', attrelid, attnum, 'INSERT')
                        """);
                ResultSet rows = columns.executeQuery()) {
            while (rows.next()) {
                notInsertable.add(rows.getString(1));
            }
        }

        assertThat(notInsertable).containsExactly("sequence_number");
    }

    @Test
    void aGrantAcceptsATextOfTheSameClinicAndPurpose() throws SQLException {
        assertThat(insertGrant(ContactPurpose.APPOINTMENT_REMINDERS, remindersText, null))
                .isEqualTo(1);
        assertThat(insertGrant(ContactPurpose.MARKETING, marketingText, guardian))
                .isEqualTo(1);
    }

    @Test
    void aGrantNeverNamesAnotherClinicsText() {
        assertForeignKeyViolation(() -> insertGrant(ContactPurpose.APPOINTMENT_REMINDERS, otherClinicsText, null));
    }

    @Test
    void aGrantNeverNamesAnotherPurposesText() {
        assertForeignKeyViolation(() -> insertGrant(ContactPurpose.APPOINTMENT_REMINDERS, marketingText, null));
    }

    @Test
    void aGrantAlwaysNamesAText() {
        SQLException refused = catchThrowableOfType(
                SQLException.class, () -> insertGrant(ContactPurpose.APPOINTMENT_REMINDERS, null, null));

        assertThat(refused.getSQLState()).as("check violation").isEqualTo("23514");
    }

    @Test
    void aRepresentativeIsAGuardianOfTheSamePatient() {
        assertForeignKeyViolation(() -> insertGrant(ContactPurpose.APPOINTMENT_REMINDERS, remindersText, relative));
        assertForeignKeyViolation(
                () -> insertGrant(ContactPurpose.APPOINTMENT_REMINDERS, remindersText, otherPatientsGuardian));
    }

    @Test
    void aGuardianWithConsentsKeepsItsKind() {
        assertForeignKeyViolation(() -> executeAsApplication(
                "UPDATE patient_contact SET kind = 'FAMILY', version = version + 1 WHERE id = ?", guardian));
    }

    private long sequenceNumberOf(UUID consentRecord) {
        return TenantContext.<Long, RuntimeException>callAs(
                CLINIC,
                () -> transaction.execute(
                        status -> records.findById(consentRecord).orElseThrow().getSequenceNumber()));
    }

    /** The sequence numbers of the patient's records, as the repository orders them. */
    private List<@Nullable Long> storedOrder() {
        return TenantContext.<List<@Nullable Long>, RuntimeException>callAs(
                CLINIC,
                () -> transaction.execute(status -> records.findByPatientIdOrderBySequenceNumber(patient).stream()
                        .map(ConsentRecord::getSequenceNumber)
                        .toList()));
    }

    private static ConsentText text(ContactPurpose purpose) {
        return new ConsentText(purpose, "es", 1, "Texto legal inventado de " + purpose);
    }

    private static PatientContact contact(UUID patient, PatientContactKind kind) {
        return new PatientContact(patient, kind, "Contacto inventado " + kind);
    }

    private int insertGrant(ContactPurpose purpose, @Nullable UUID text, @Nullable UUID representative)
            throws SQLException {
        return insertGrant(UUID.randomUUID(), purpose, text, representative);
    }

    private int insertGrant(UUID id, ContactPurpose purpose, @Nullable UUID text, @Nullable UUID representative)
            throws SQLException {
        try (Connection connection = connectAsApplication()) {
            connection.setAutoCommit(false);
            setClinic(connection);
            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO consent_record (id, tenant_id, patient_id, purpose, channel, action, obtained_via,
                                                consent_text_id, representative_contact_id, representative_kind,
                                                created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'EMAIL', 'GRANTED', 'IN_PERSON', ?, ?, ?, now(), now())
                    """)) {
                insert.setObject(1, id);
                insert.setObject(2, CLINIC);
                insert.setObject(3, patient);
                insert.setString(4, purpose.name());
                insert.setObject(5, text);
                insert.setObject(6, representative);
                insert.setString(7, representative == null ? null : PatientContactKind.GUARDIAN.name());
                int inserted = insert.executeUpdate();
                connection.commit();
                return inserted;
            }
        }
    }

    private static void executeAsApplication(String sql, UUID id) throws SQLException {
        try (Connection connection = connectAsApplication()) {
            connection.setAutoCommit(false);
            setClinic(connection);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, id);
                statement.executeUpdate();
            }
            connection.commit();
        }
    }

    private static void setClinic(Connection connection) throws SQLException {
        try (PreparedStatement tenant = connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
            tenant.setString(1, CLINIC.toString());
            tenant.execute();
        }
    }

    private static void assertForeignKeyViolation(ThrowingCallable insert) {
        SQLException refused = catchThrowableOfType(SQLException.class, insert::call);

        assertThat(refused.getSQLState()).as("foreign key violation").isEqualTo("23503");
    }

    @FunctionalInterface
    private interface ThrowingCallable {
        void call() throws SQLException;
    }
}
