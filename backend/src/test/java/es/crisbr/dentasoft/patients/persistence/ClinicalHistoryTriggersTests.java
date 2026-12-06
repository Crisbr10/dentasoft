package es.crisbr.dentasoft.patients.persistence;

import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.patients.AllergySeverity;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The database keeps the history of changes of medical histories and allergies (V019, ADR 0027): a change the
 * application writes without its copy, or without a new version, is refused when the transaction commits, so the
 * previous version is never lost. The error names only identifiers.
 */
@IntegrationTest
class ClinicalHistoryTriggersTests {

    private static final UUID CLINIC = TestData.CLINIC_A.id();
    private static final String SUBSTANCE = "Sustancia inventada berilo-3361";
    private static final String CONDITIONS = "Antecedente inventado jade-4472";

    @Autowired
    private PatientRepository patients;

    @Autowired
    private NationalIds nationalIds;

    @Autowired
    private ClinicalHistoryRecorder recorder;

    @Autowired
    private TransactionTemplate transaction;

    private UUID history;
    private UUID allergy;

    @BeforeEach
    void storeRecords() throws SQLException {
        TenancyTestDatabase.insertClinics();
        TenantContext.runAs(
                CLINIC,
                () -> transaction.executeWithoutResult(status -> {
                    Patient patient = patients.save(PatientTestData.patient(0, nationalIds));
                    MedicalHistory medicalHistory = new MedicalHistory(patient.getId());
                    medicalHistory.setConditions(CONDITIONS);
                    history = recorder.record(medicalHistory, ClinicalChange.CREATED)
                            .getId();
                    allergy = recorder.record(
                                    new Allergy(patient.getId(), SUBSTANCE, AllergySeverity.SEVERE),
                                    ClinicalChange.CREATED,
                                    null)
                            .getId();
                }));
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

    /** A new version needs its copy: without it, the version it replaces would be the last one kept. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE allergy SET severity = 'MILD', version = version + 1 WHERE id = ?",
                "UPDATE medical_history SET notes = conditions, version = version + 1 WHERE id = ?"
            })
    void aNewVersionWithoutItsCopyIsRefusedAtCommit(String update) throws SQLException {
        assertRefusedAtCommit(update);
    }

    /** A change that keeps the version would reuse the copy of the version it overwrites. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE allergy SET notes = substance WHERE id = ?",
                "UPDATE allergy SET severity = 'MILD' WHERE id = ?",
                "UPDATE medical_history SET notes = conditions WHERE id = ?",
                "UPDATE medical_history SET conditions = notes WHERE id = ?"
            })
    void aChangeThatKeepsTheVersionIsRefusedAtCommit(String update) throws SQLException {
        assertRefusedAtCommit(update);
    }

    private void assertRefusedAtCommit(String update) throws SQLException {
        UUID id = update.contains("allergy") ? allergy : history;
        try (Connection connection = connectAsApplication()) {
            connection.setAutoCommit(false);
            try (PreparedStatement tenant =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                tenant.setString(1, CLINIC.toString());
                tenant.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(update)) {
                statement.setObject(1, id);
                // Accepted while the transaction is open: the check is deferred to the commit.
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }

            SQLException refused = catchThrowableOfType(SQLException.class, connection::commit);

            assertThat(refused.getSQLState()).isEqualTo("23000");
            assertThat(refused.getMessage()).contains(id.toString()).doesNotContain(SUBSTANCE, CONDITIONS);
        }
        String table = update.contains("allergy") ? "allergy" : "medical_history";
        assertThat(TenancyTestDatabase.storedRow(table, CLINIC, id).orElseThrow())
                .as("the row as it was before")
                .contains("\"version\": 0");
    }
}
