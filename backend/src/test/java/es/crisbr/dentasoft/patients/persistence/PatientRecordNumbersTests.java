package es.crisbr.dentasoft.patients.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The record number counter of each clinic ({@code patient_record_counter}, V017): it starts at 1, a rolled-back
 * admission leaves no gap, and Row Level Security keeps each clinic's counter its own.
 */
@IntegrationTest
class PatientRecordNumbersTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();

    @Autowired
    private PatientRecordNumbers recordNumbers;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void insertClinics() throws SQLException {
        TenancyTestDatabase.insertClinics();
    }

    @AfterEach
    void deleteClinics() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("patient", "patient_record_counter"));
    }

    @Test
    void theFirstNumberIsOneAndEachNextOneFollows() {
        assertThat(asClinic(CLINIC_A, recordNumbers::next)).isEqualTo(1);
        assertThat(asClinic(CLINIC_A, recordNumbers::next)).isEqualTo(2);
        assertThat(asClinic(CLINIC_B, recordNumbers::next)).isEqualTo(1);
    }

    /** A failed admission rolls back its number with it: the next admission gets the same number, so no gap. */
    @Test
    void aRolledBackAdmissionLeavesNoGap() {
        assertThat(asClinic(CLINIC_A, recordNumbers::next)).isEqualTo(1);

        assertThatThrownBy(() -> asClinic(CLINIC_A, () -> {
                    Patient patient = new Patient(recordNumbers.next(), "Ana", "Prueba");
                    patients.saveAndFlush(patient);
                    throw new IllegalStateException("the admission fails after its insert");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(asClinic(CLINIC_A, recordNumbers::next)).isEqualTo(2);
        assertThat(asClinic(CLINIC_A, () -> patients.count())).isZero();
    }

    /** Outside a transaction the lock would end with the statement: refused. */
    @Test
    void aNumberIsOnlyGivenInsideATransaction() {
        assertThatThrownBy(() -> TenantContext.callAs(CLINIC_A, recordNumbers::next))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void aClinicNeverSeesNorChangesAnotherClinicsCounter() {
        asClinic(CLINIC_A, recordNumbers::next);
        asClinic(CLINIC_B, recordNumbers::next);

        assertThat(asClinic(
                        CLINIC_A,
                        () -> jdbc.sql("SELECT tenant_id FROM patient_record_counter")
                                .query(UUID.class)
                                .list()))
                .containsExactly(CLINIC_A);
        assertThat(asClinic(
                        CLINIC_A,
                        () -> jdbc.sql("UPDATE patient_record_counter SET last_value = 100 WHERE tenant_id = :clinic")
                                .param("clinic", CLINIC_B)
                                .update()))
                .isZero();
        assertThatThrownBy(() -> asClinic(
                        CLINIC_A,
                        () -> jdbc.sql(
                                        "INSERT INTO patient_record_counter (tenant_id, last_value) VALUES (:clinic, 50)")
                                .param("clinic", UUID.randomUUID())
                                .update()))
                .rootCause()
                .hasMessageContaining("row-level security");
        assertThat(asClinic(CLINIC_B, recordNumbers::next)).isEqualTo(2);
    }

    private <T> T asClinic(UUID clinic, Supplier<T> work) {
        return TenantContext.callAs(clinic, () -> transaction.execute(status -> work.get()));
    }
}
