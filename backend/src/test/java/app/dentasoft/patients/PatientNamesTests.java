package app.dentasoft.patients;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestPostgresConfiguration;
import app.dentasoft.WithJwtUser;
import app.dentasoft.patients.PatientNames.PatientName;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.tenancy.ClinicTransactions;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * {@link PatientNames} against the database (M06-T05): who sees a deactivated patient's name (ADR 0029), and that
 * neither a blocked patient (ADR 0039) nor another clinic's is ever found. Every value is invented.
 */
@IntegrationTest
class PatientNamesTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();

    @Autowired
    private PatientNames names;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private ClinicTransactions transactions;

    private UUID inUse;
    private UUID deactivated;
    private UUID blocked;
    private UUID otherClinics;

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        inUse = insert(CLINIC_A, 1, "Activa");
        deactivated = insert(CLINIC_A, 2, "Debaja");
        blocked = insert(CLINIC_A, 3, "Bloqueada");
        otherClinics = insert(CLINIC_B, 1, "Vecina");
        update("UPDATE patient SET deleted_at = now() WHERE id = ?", deactivated);
        update("UPDATE patient SET deleted_at = now(), blocked_at = now() WHERE id = ?", blocked);
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("patient"));
    }

    @Test
    @WithJwtUser(roles = {"RECEPCION", "ODONTOLOGO"})
    void aDeactivatedPatientHasNoNameForAnyoneButTheAdministrator() {
        assertThat(read())
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        inUse, new PatientName("Activa", "Prueba", false),
                        deactivated, new PatientName(null, null, true)));
    }

    /** The administrator's role counts whatever others the user has (M02-T13). */
    @Test
    @WithJwtUser(roles = {"RECEPCION", "ADMIN_CLINICA"})
    void theAdministratorSeesItAlsoWithOtherRoles() {
        assertThat(read())
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        inUse, new PatientName("Activa", "Prueba", false),
                        deactivated, new PatientName("Debaja", "Prueba", true)));
    }

    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void nothingIsReadWithoutPatients() {
        assertThat(transactions.call(CLINIC_A, () -> names.of(List.of()))).isEmpty();
    }

    /** Asks clinic A for every patient, the blocked one and the other clinic's included. */
    private Map<UUID, PatientName> read() {
        return transactions.call(CLINIC_A, () -> names.of(List.of(inUse, deactivated, blocked, otherClinics)));
    }

    private UUID insert(UUID clinic, int recordNumber, String givenName) {
        return transactions.call(
                clinic,
                () -> patients.save(new Patient(recordNumber, givenName, "Prueba"))
                        .getId());
    }

    /** Without the triggers that ask for the reason of the change: only its result matters here. */
    private static void update(String sql, UUID patient) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsSuperuser()) {
            try (PreparedStatement replica = connection.prepareStatement("SET session_replication_role = replica")) {
                replica.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, patient);
                assertThat(statement.executeUpdate()).isOne();
            }
        }
    }
}
