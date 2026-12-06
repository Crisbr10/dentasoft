package es.crisbr.dentasoft.patients.persistence;

import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.patients.PatientDeactivationReason;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The database keeps the history of a patient's status whole (V021, ADR 0029), whatever the application does: a change
 * of status is never edited nor deleted, each one has a reason of its own action's list, and no patient is deactivated
 * or reactivated without its row in {@code patient_status_change}.
 */
@IntegrationTest
class PatientStatusTablesTests {

    private static final UUID CLINIC = TestData.CLINIC_A.id();

    /** integrity_constraint_violation, raised by the trigger at commit. */
    private static final String REFUSED_BY_TRIGGER = "23000";

    @Autowired
    private PatientRepository patients;

    @Autowired
    private PatientStatusChangeRepository changes;

    @Autowired
    private NationalIds nationalIds;

    @Autowired
    private TransactionTemplate transaction;

    private UUID patient;
    private UUID change;

    @BeforeEach
    void storeRows() throws SQLException {
        TenancyTestDatabase.insertClinics();
        TenantContext.runAs(
                CLINIC,
                () -> transaction.executeWithoutResult(status -> {
                    patient = patients.save(PatientTestData.patient(0, nationalIds))
                            .getId();
                    UUID other = patients.save(PatientTestData.patient(1, nationalIds))
                            .getId();
                    // A row of another patient, only to try to change it.
                    change = changes.save(
                                    PatientStatusChange.deactivation(other, PatientDeactivationReason.DUPLICATE, 99))
                            .getId();
                }));
    }

    @AfterEach
    void deleteClinics() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("patient_status_change", "patient"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE patient_status_change SET reason = 'TRANSFERRED' WHERE id = ?",
                "UPDATE patient_status_change SET action = 'REACTIVATED' WHERE id = ?",
                "DELETE FROM patient_status_change WHERE id = ?"
            })
    void statusChangesAreNeverChangedNorDeleted(String statement) {
        SQLException refused = catchThrowableOfType(SQLException.class, () -> executeAsApplication(statement, change));

        assertThat(refused.getSQLState()).as("insufficient privilege").isEqualTo("42501");
    }

    @Test
    void aDeactivationWithItsRowIsAccepted() throws SQLException {
        assertThatNoException().isThrownBy(() -> changeStatus(true, "DEACTIVATED", "TRANSFERRED", 1));

        assertThat(storedStatus()).isEqualTo(new Status(true, 1));
    }

    @Test
    void aReactivationWithItsRowIsAccepted() throws SQLException {
        changeStatus(true, "DEACTIVATED", "TRANSFERRED", 1);

        assertThatNoException().isThrownBy(() -> changeStatus(false, "REACTIVATED", "PATIENT_RETURNED", 1));

        assertThat(storedStatus()).isEqualTo(new Status(false, 2));
    }

    @Test
    void aDeactivationWithoutItsRowIsRefused() throws SQLException {
        assertRefusedByTrigger(() -> executeAsApplication(
                "UPDATE patient SET deleted_at = now(), version = version + 1 WHERE id = ?", patient));

        assertThat(storedStatus()).isEqualTo(new Status(false, 0));
    }

    @Test
    void aDeactivationWithTheRowOfAnotherActionIsRefused() throws SQLException {
        assertRefusedByTrigger(() -> changeStatus(true, "REACTIVATED", "PATIENT_RETURNED", 1));

        assertThat(storedStatus()).isEqualTo(new Status(false, 0));
    }

    @Test
    void aReactivationWithTheRowOfADeactivationIsRefused() throws SQLException {
        changeStatus(true, "DEACTIVATED", "TRANSFERRED", 1);

        assertRefusedByTrigger(() -> changeStatus(false, "DEACTIVATED", "DUPLICATE", 1));

        assertThat(storedStatus()).isEqualTo(new Status(true, 1));
    }

    /** Without a new version, the row of an earlier change of the same version would pass for this one. */
    @Test
    void aChangeOfStatusThatKeepsTheVersionIsRefused() throws SQLException {
        assertRefusedByTrigger(() -> changeStatus(true, "DEACTIVATED", "TRANSFERRED", 0));

        assertThat(storedStatus()).isEqualTo(new Status(false, 0));
    }

    /** Lowering the version first would let a new change of status reuse the row of an older one (V022). */
    @Test
    void aChangeOfStatusNeverReusesTheRowOfAnOlderVersion() throws SQLException {
        changeStatus(true, "DEACTIVATED", "TRANSFERRED", 1);
        changeStatus(false, "REACTIVATED", "PATIENT_RETURNED", 1);

        assertRefusedByTrigger(() -> executeAsApplication(
                patient,
                "UPDATE patient SET version = 0 WHERE id = ?",
                "UPDATE patient SET deleted_at = now(), version = 1 WHERE id = ?"));

        assertThat(storedStatus()).isEqualTo(new Status(false, 2));
    }

    @Test
    void theVersionNeverGoesBack() {
        assertRefusedByTrigger(
                () -> executeAsApplication("UPDATE patient SET version = version - 1 WHERE id = ?", patient));
    }

    @Test
    void anUpdateThatKeepsTheStatusNeedsNoRow() {
        assertThatNoException()
                .isThrownBy(() -> executeAsApplication(
                        "UPDATE patient SET updated_at = now(), version = version + 1 WHERE id = ?", patient));
    }

    @Test
    void aPatientIsNeverCreatedDeactivated() {
        // A copy of the stored patient, with every column it has, a new id and number, and deleted_at set.
        assertRefusedByTrigger(() -> executeAsApplication("""
                INSERT INTO patient
                SELECT r.* FROM patient p,
                     jsonb_populate_record(NULL::patient, to_jsonb(p) || jsonb_build_object(
                         'id', gen_random_uuid(), 'record_number', p.record_number + 1000, 'deleted_at', now())) r
                WHERE p.id = ?
                """, patient));
    }

    @Test
    void aReasonBelongsToItsAction() {
        SQLException refused = catchThrowableOfType(
                SQLException.class, () -> changeStatus(true, "DEACTIVATED", "PATIENT_RETURNED", 1));

        assertThat(refused.getSQLState()).as("check violation").isEqualTo("23514");
    }

    /** Inserts the row of the change and updates the patient, in one transaction, as the application. */
    private void changeStatus(boolean deactivate, String action, String reason, int versionIncrement)
            throws SQLException {
        try (Connection connection = connectAsApplication()) {
            connection.setAutoCommit(false);
            setClinic(connection);
            try (PreparedStatement insert = connection.prepareStatement("""
                            INSERT INTO patient_status_change (id, tenant_id, patient_id, action, reason, patient_version,
                                                               created_at, updated_at)
                            SELECT gen_random_uuid(), tenant_id, id, ?, ?, version + ?, now(), now()
                            FROM patient WHERE id = ?
                            """);
                    PreparedStatement update = connection.prepareStatement("UPDATE patient SET deleted_at = "
                            + (deactivate ? "now()" : "NULL") + ", version = version + ? WHERE id = ?")) {
                insert.setString(1, action);
                insert.setString(2, reason);
                insert.setInt(3, versionIncrement);
                insert.setObject(4, patient);
                insert.executeUpdate();
                update.setInt(1, versionIncrement);
                update.setObject(2, patient);
                update.executeUpdate();
            }
            connection.commit();
        }
    }

    private Status storedStatus() throws SQLException {
        try (Connection connection = connectAsApplication()) {
            connection.setAutoCommit(false);
            setClinic(connection);
            try (PreparedStatement select =
                    connection.prepareStatement("SELECT deleted_at IS NOT NULL, version FROM patient WHERE id = ?")) {
                select.setObject(1, patient);
                try (ResultSet row = select.executeQuery()) {
                    assertThat(row.next()).isTrue();
                    return new Status(row.getBoolean(1), row.getLong(2));
                }
            } finally {
                connection.rollback();
            }
        }
    }

    private static void executeAsApplication(String sql, UUID id) throws SQLException {
        executeAsApplication(id, sql);
    }

    /** Runs each statement with {@code id} as its parameter, in one transaction, as the application. */
    private static void executeAsApplication(UUID id, String... statements) throws SQLException {
        try (Connection connection = connectAsApplication()) {
            connection.setAutoCommit(false);
            setClinic(connection);
            for (String sql : statements) {
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setObject(1, id);
                    statement.executeUpdate();
                }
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

    private static void assertRefusedByTrigger(ThrowingCallable change) {
        SQLException refused = catchThrowableOfType(SQLException.class, change::call);

        assertThat((Throwable) refused).as("change of status refused").isNotNull();
        assertThat(refused.getSQLState()).isEqualTo(REFUSED_BY_TRIGGER);
    }

    private record Status(boolean deactivated, long version) {}

    @FunctionalInterface
    private interface ThrowingCallable {
        void call() throws SQLException;
    }
}
