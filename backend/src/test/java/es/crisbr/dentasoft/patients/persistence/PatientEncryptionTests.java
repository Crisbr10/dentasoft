package es.crisbr.dentasoft.patients.persistence;

import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsOwner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.patients.AllergySeverity;
import es.crisbr.dentasoft.shared.FieldDecryptionException;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The sensitive columns of the patients module against PostgreSQL (V016, ADR 0026): what is stored is never the
 * value, a value only decrypts in the clinic and the column it was encrypted for, a patient is found by document
 * without decrypting anything else, and no decrypted value reaches a log, an error message or a {@code toString()}.
 *
 * <p>Every value is invented, and unusual enough that it appears in the output only if something put it there.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PatientEncryptionTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();

    /** What an encrypted column holds: the key version of the tests and base64. */
    private static final String STORED = "v1:[A-Za-z0-9+/]+={0,2}";

    private static final String DOCUMENT = PatientTestData.document(0);
    private static final String CONDITIONS = "Antecedente inventado zafiro-4471";
    private static final String MEDICATIONS = "Medicamento inventado topacio-5582";
    private static final String HISTORY_NOTES = "Observación inventada ámbar-6693";
    private static final String SUBSTANCE = "Sustancia inventada cuarzo-7704";
    private static final String ALLERGY_NOTES = "Reacción inventada ópalo-8815";
    private static final List<String> VALUES =
            List.of(DOCUMENT, CONDITIONS, MEDICATIONS, HISTORY_NOTES, SUBSTANCE, ALLERGY_NOTES);

    @Autowired
    private PatientRepository patients;

    @Autowired
    private MedicalHistoryRepository histories;

    @Autowired
    private AllergyRepository allergies;

    @Autowired
    private NationalIds nationalIds;

    @Autowired
    private ClinicalHistoryRecorder recorder;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcClient jdbc;

    private record Stored(UUID patient, UUID history, UUID allergy) {}

    @BeforeEach
    void insertClinics() throws SQLException {
        TenancyTestDatabase.insertClinics();
    }

    @AfterEach
    void deleteClinics() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "allergy_version",
                "medical_history_version",
                "allergy",
                "medical_history",
                "patient_contact",
                "patient"));
    }

    @Test
    void sensitiveColumnsAreStoredEncryptedAndReadBack() throws SQLException {
        Stored stored = store(CLINIC_A, 0);

        assertThat(List.of(
                        raw(CLINIC_A, "SELECT national_id FROM patient WHERE id = ?", stored.patient()),
                        raw(CLINIC_A, "SELECT conditions FROM medical_history WHERE id = ?", stored.history()),
                        raw(CLINIC_A, "SELECT medications FROM medical_history WHERE id = ?", stored.history()),
                        raw(CLINIC_A, "SELECT notes FROM medical_history WHERE id = ?", stored.history()),
                        raw(CLINIC_A, "SELECT substance FROM allergy WHERE id = ?", stored.allergy()),
                        raw(CLINIC_A, "SELECT notes FROM allergy WHERE id = ?", stored.allergy())))
                .allSatisfy(column -> assertThat(column).matches(STORED))
                // Even equal values would be stored differently: none repeats.
                .doesNotHaveDuplicates();
        assertThat(storedRow("patient", stored.patient())
                        + storedRow("medical_history", stored.history())
                        + storedRow("allergy", stored.allergy()))
                .doesNotContain(VALUES);

        assertThat(asClinic(CLINIC_A, () -> {
                    Patient patient = patients.findById(stored.patient()).orElseThrow();
                    MedicalHistory history =
                            histories.findById(stored.history()).orElseThrow();
                    Allergy allergy = allergies.findById(stored.allergy()).orElseThrow();
                    return List.of(
                            patient.getNationalId(),
                            history.getConditions(),
                            history.getMedications(),
                            history.getNotes(),
                            allergy.getSubstance(),
                            allergy.getNotes());
                }))
                .isEqualTo(VALUES);
    }

    /** The copies of the history of changes (V019) are encrypted too, each column with its own context. */
    @Test
    void copiesAreStoredEncryptedWithTheirOwnColumns() throws SQLException {
        Stored stored = store(CLINIC_A, 0);
        String copyOfHistory = "medical_history_id = ?";
        String copyOfAllergy = "allergy_id = ?";

        List<String> columns = List.of(
                raw(
                        CLINIC_A,
                        "SELECT conditions FROM medical_history_version WHERE " + copyOfHistory,
                        stored.history()),
                raw(
                        CLINIC_A,
                        "SELECT medications FROM medical_history_version WHERE " + copyOfHistory,
                        stored.history()),
                raw(CLINIC_A, "SELECT notes FROM medical_history_version WHERE " + copyOfHistory, stored.history()),
                raw(CLINIC_A, "SELECT substance FROM allergy_version WHERE " + copyOfAllergy, stored.allergy()),
                raw(CLINIC_A, "SELECT notes FROM allergy_version WHERE " + copyOfAllergy, stored.allergy()));
        assertThat(columns)
                .allSatisfy(column -> assertThat(column).matches(STORED))
                .doesNotHaveDuplicates();
        assertThat(columns)
                .doesNotContain(raw(CLINIC_A, "SELECT substance FROM allergy WHERE id = ?", stored.allergy()));

        // A copy's ciphertext is not the record's: put back in the record, it is not decrypted.
        tamper(
                CLINIC_A,
                "allergy",
                "UPDATE allergy SET substance = (SELECT substance FROM allergy_version WHERE allergy_id = ?) WHERE id = ?",
                stored.allergy(),
                stored.allergy());
        Throwable failure = catchThrowable(() -> asClinic(CLINIC_A, () -> allergies.findById(stored.allergy())));
        assertThat(causes(failure)).hasAtLeastOneElementOfType(FieldDecryptionException.class);
        assertMessagesLeaveOutEveryValue(failure);
    }

    @Test
    void aPatientIsFoundByDocumentWithoutDecryptingAnyOther() throws SQLException {
        Stored wanted = store(CLINIC_A, 0);
        Stored other = store(CLINIC_A, 1);
        store(CLINIC_B, 0);
        // The other patient's document can no longer be decrypted: a search that read every row would fail.
        String undecryptable = "v1:" + Base64.getEncoder().encodeToString(new byte[40]);
        update(CLINIC_A, "UPDATE patient SET national_id = ? WHERE id = ?", undecryptable, other.patient());

        // Typed in another way than it was stored.
        List<String> found = asClinic(
                CLINIC_A,
                () -> patients.findAllByNationalIdHash(nationalIds.hashOf(" x-0000000-t ")).stream()
                        .map(patient -> patient.getId() + " " + patient.getNationalId())
                        .toList());

        assertThat(found).containsExactly(wanted.patient() + " " + DOCUMENT);
        assertThat(causes(catchThrowable(() -> asClinic(CLINIC_A, () -> patients.findById(other.patient())))))
                .hasAtLeastOneElementOfType(FieldDecryptionException.class);
    }

    @Test
    void theIndexOfADocumentIsStoredWithItAndDiffersBetweenClinics() throws SQLException {
        Stored inA = store(CLINIC_A, 0);
        Stored inB = store(CLINIC_B, 0);

        String hashInA = raw(CLINIC_A, "SELECT national_id_hash FROM patient WHERE id = ?", inA.patient());
        String hashInB = raw(CLINIC_B, "SELECT national_id_hash FROM patient WHERE id = ?", inB.patient());

        assertThat(hashInA)
                .isEqualTo(TenantContext.<String, RuntimeException>callAs(CLINIC_A, () -> nationalIds.hashOf(DOCUMENT)))
                .isNotEqualTo(hashInB);
        // Removing the document removes its index too.
        asClinic(CLINIC_A, () -> {
            patients.findById(inA.patient()).orElseThrow().setNationalId(null);
            return null;
        });
        assertThat(raw(
                        CLINIC_A,
                        "SELECT concat(national_id, '|', national_id_hash) FROM patient WHERE id = ?",
                        inA.patient()))
                .isEqualTo("|");
    }

    @Test
    void aValueMovedToAnotherColumnIsNotDecrypted() throws SQLException {
        Stored stored = store(CLINIC_A, 0);
        tamper(CLINIC_A, "allergy", "UPDATE allergy SET notes = substance WHERE id = ?", stored.allergy());

        Throwable failure = catchThrowable(() -> asClinic(CLINIC_A, () -> allergies.findById(stored.allergy())));

        assertThat(causes(failure)).hasAtLeastOneElementOfType(FieldDecryptionException.class);
        assertMessagesLeaveOutEveryValue(failure);
    }

    @Test
    void aValueMovedToAnotherClinicIsNotDecrypted() throws SQLException {
        Stored inA = store(CLINIC_A, 0);
        Stored inB = store(CLINIC_B, 1);
        // The same column and the same text, but another clinic's row.
        String fromA = raw(CLINIC_A, "SELECT substance FROM allergy WHERE id = ?", inA.allergy());
        tamper(CLINIC_B, "allergy", "UPDATE allergy SET substance = ? WHERE id = ?", fromA, inB.allergy());

        Throwable failure = catchThrowable(() -> asClinic(CLINIC_B, () -> allergies.findById(inB.allergy())));

        assertThat(causes(failure)).hasAtLeastOneElementOfType(FieldDecryptionException.class);
        assertMessagesLeaveOutEveryValue(failure);
    }

    @Test
    void theDatabaseRefusesAValueInClear(CapturedOutput output) throws SQLException {
        Stored stored = store(CLINIC_A, 0);
        String before = storedRow("allergy", stored.allergy()) + storedRow("patient", stored.patient());

        Throwable inClear = catchThrowable(() -> asClinic(
                CLINIC_A,
                () -> jdbc.sql("UPDATE allergy SET substance = ? WHERE id = ?")
                        .params(SUBSTANCE, stored.allergy())
                        .update()));
        Throwable withoutIndex = catchThrowable(() -> asClinic(
                CLINIC_A,
                () -> jdbc.sql("UPDATE patient SET national_id_hash = NULL WHERE id = ?")
                        .param(stored.patient())
                        .update()));

        // check_violation, both.
        assertThat(sqlState(inClear)).isEqualTo("23514");
        assertThat(sqlState(withoutIndex)).isEqualTo("23514");
        assertThat(storedRow("allergy", stored.allergy()) + storedRow("patient", stored.patient()))
                .isEqualTo(before);
        assertMessagesLeaveOutEveryValue(inClear);
        assertThat(output.getAll()).doesNotContain(VALUES);
    }

    @Test
    void readingAnEntityDoesNotStoreItAgain() throws SQLException {
        Stored stored = store(CLINIC_A, 0);
        String before = storedRow("allergy", stored.allergy()) + storedRow("medical_history", stored.history());

        // Encrypting again would change the row even with the same values: nothing may look changed after a read.
        asClinic(CLINIC_A, () -> {
            allergies.findById(stored.allergy()).orElseThrow();
            histories.findById(stored.history()).orElseThrow();
            allergies.flush();
            return null;
        });

        assertThat(storedRow("allergy", stored.allergy()) + storedRow("medical_history", stored.history()))
                .isEqualTo(before);
    }

    @Test
    void noDecryptedValueReachesTheLogNorAnErrorNorToString(CapturedOutput output) throws SQLException {
        Stored stored = store(CLINIC_A, 0);
        List<String> texts = asClinic(CLINIC_A, () -> {
            Patient patient = patients.findAllByNationalIdHash(nationalIds.hashOf(DOCUMENT))
                    .getFirst();
            // Read, so every value has been decrypted by now.
            MedicalHistory history = histories.findById(stored.history()).orElseThrow();
            Allergy allergy = allergies.findById(stored.allergy()).orElseThrow();
            assertThat(history.getConditions()).isEqualTo(CONDITIONS);
            assertThat(allergy.getSubstance()).isEqualTo(SUBSTANCE);
            return List.of(
                    String.valueOf(patient),
                    String.valueOf(history),
                    String.valueOf(allergy),
                    String.valueOf(nationalIds.of(DOCUMENT)));
        });
        tamper(
                CLINIC_A,
                "medical_history",
                "UPDATE medical_history SET notes = conditions WHERE id = ?",
                stored.history());
        Throwable failure = catchThrowable(() -> asClinic(CLINIC_A, () -> histories.findById(stored.history())));

        assertThat(causes(failure)).hasAtLeastOneElementOfType(FieldDecryptionException.class);
        assertMessagesLeaveOutEveryValue(failure);
        assertThat(texts).allSatisfy(text -> assertThat(text).doesNotContain(VALUES));
        assertThat(output.getAll()).doesNotContain(VALUES);
    }

    /** A patient with a history and an allergy, every sensitive column filled, stored for {@code clinic}. */
    private Stored store(UUID clinic, int n) {
        return asClinic(clinic, () -> {
            Patient patient = patients.save(PatientTestData.patient(n, nationalIds));
            MedicalHistory history = new MedicalHistory(patient.getId());
            history.setConditions(CONDITIONS);
            history.setMedications(MEDICATIONS);
            history.setNotes(HISTORY_NOTES);
            Allergy allergy = new Allergy(patient.getId(), SUBSTANCE, AllergySeverity.SEVERE);
            allergy.setNotes(ALLERGY_NOTES);
            return new Stored(
                    patient.getId(),
                    recorder.record(history, ClinicalChange.CREATED).getId(),
                    recorder.record(allergy, ClinicalChange.CREATED, null).getId());
        });
    }

    /** {@code work} with {@code clinic} active, in a transaction: the path of a request. */
    private <T> T asClinic(UUID clinic, Supplier<T> work) {
        return TenantContext.callAs(clinic, () -> transaction.execute(status -> work.get()));
    }

    private static String storedRow(String table, UUID id) throws SQLException {
        return TenancyTestDatabase.storedRow(table, CLINIC_A, id).orElseThrow();
    }

    /** The first column of the row {@code sql} returns, as the owner sees it with {@code clinic} active. */
    private static String raw(UUID clinic, String sql, UUID id) throws SQLException {
        try (Connection connection = ownerConnection(clinic);
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            try (ResultSet row = statement.executeQuery()) {
                assertThat(row.next()).as("a row for %s", sql).isTrue();
                return row.getString(1);
            }
        }
    }

    /** Changes a row behind the application's back, as someone with access to the database could. */
    private static void update(UUID clinic, String sql, Object... parameters) throws SQLException {
        try (Connection connection = ownerConnection(clinic);
                PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            assertThat(statement.executeUpdate()).as("rows changed by %s", sql).isEqualTo(1);
        }
    }

    /**
     * Changes a clinical record behind the application's back, as its owner could: V019 refuses any change of
     * {@code table} without a new version and its copy, so its trigger is switched off for that one transaction, which
     * only the owner can do.
     */
    private static void tamper(UUID clinic, String table, String sql, Object... parameters) throws SQLException {
        String trigger = switch (table) {
            case "allergy" -> "ALTER TABLE allergy %s TRIGGER allergy_version_required";
            case "medical_history" -> "ALTER TABLE medical_history %s TRIGGER medical_history_version_required";
            default -> throw new IllegalArgumentException("no history trigger on " + table);
        };
        try (Connection connection = ownerConnection(clinic)) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute(trigger.formatted("DISABLE"));
            }
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < parameters.length; i++) {
                    statement.setObject(i + 1, parameters[i]);
                }
                assertThat(statement.executeUpdate())
                        .as("rows changed by %s", sql)
                        .isEqualTo(1);
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute(trigger.formatted("ENABLE"));
            }
            connection.commit();
        }
    }

    private static Connection ownerConnection(UUID clinic) throws SQLException {
        Connection connection = connectAsOwner();
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
            statement.setString(1, clinic.toString());
            statement.execute();
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        return connection;
    }

    private static void assertMessagesLeaveOutEveryValue(Throwable failure) {
        assertThat(causes(failure))
                .isNotEmpty()
                .allSatisfy(cause -> assertThat(String.valueOf(cause.getMessage()))
                        .doesNotContain(VALUES)
                        .doesNotContainPattern(STORED));
    }

    private static List<Throwable> causes(Throwable failure) {
        List<Throwable> causes = new ArrayList<>();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            causes.add(cause);
        }
        return causes;
    }

    private static String sqlState(Throwable failure) {
        return causes(failure).stream()
                .filter(SQLException.class::isInstance)
                .map(cause -> ((SQLException) cause).getSQLState())
                .findFirst()
                .orElse(null);
    }
}
