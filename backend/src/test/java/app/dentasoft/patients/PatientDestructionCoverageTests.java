package app.dentasoft.patients;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Destroying a patient deletes every table with their data (M04-T08, ADR 0039): a new table with a {@code patient_id},
 * or one that references such a table, fails here until {@code delete_patient_rows}, the function {@code
 * destroy_patient} and {@code reapply_patient_destruction} call, deletes its rows. The tables are read from the
 * migrated schema, and the deletions from the function the database holds, never from lists kept by hand.
 */
@IntegrationTest
class PatientDestructionCoverageTests {

    /** What a destruction keeps on purpose: the record of the erasure, with no personal data and no foreign key. */
    private static final Set<String> KEPT = Set.of("patient_erasure");

    /** The deletions are one function that destroy_patient and reapply_patient_destruction both call. */
    private static final String DELETE_PATIENT_ROWS =
            "SELECT pg_get_functiondef('public.delete_patient_rows(uuid, uuid)'::regprocedure)";

    private static final String DESTROY_PATIENT =
            "SELECT pg_get_functiondef('public.destroy_patient(uuid)'::regprocedure)";

    private static final String REAPPLY_PATIENT_DESTRUCTION =
            "SELECT pg_get_functiondef('public.reapply_patient_destruction(uuid, uuid, uuid, jsonb)'::regprocedure)";

    private static final Pattern DELETE = Pattern.compile("DELETE FROM public\\.(\\w+)");

    @Test
    void destroyingAPatientDeletesEveryTableWithTheirData() throws SQLException {
        Set<String> patientTables = PatientExportCoverageTests.query(PatientExportCoverageTests.PATIENT_TABLES);
        Set<String> deleted = deletedTables();

        // Today's tables, as a check that the query still finds them: a new one must be deleted too.
        assertThat(patientTables)
                .contains(
                        "patient",
                        "patient_contact",
                        "medical_history",
                        "medical_history_version",
                        "allergy",
                        "allergy_version",
                        "consent_record",
                        "patient_status_change",
                        "patient_legal_hold",
                        "document",
                        "appointment",
                        "appointment_status_history");
        assertThat(deleted)
                .as("tables with a patient's data that delete_patient_rows does not delete")
                .containsAll(patientTables.stream()
                        .filter(table -> !KEPT.contains(table))
                        .toList());
    }

    /** The record that stays has no foreign key to the patient, so deleting the patient never touches it. */
    @Test
    void onlyTheRecordIsKeptAndItIsNeverDeleted() throws SQLException {
        assertThat(deletedTables()).doesNotContainAnyElementsOf(KEPT);
        assertThat(PatientExportCoverageTests.query("""
                        SELECT conname FROM pg_constraint
                        WHERE conrelid = 'public.patient_erasure'::regclass AND contype = 'f'
                          AND confrelid = 'public.patient'::regclass""")).isEmpty();
    }

    /**
     * Both ways of destroying a patient, the application's and the one after a restore, delete through the same
     * function and never on their own: a table deleted in only one of them would be left behind by the other.
     */
    @Test
    void bothWaysOfDestroyingAPatientDeleteThroughTheSameFunction() throws SQLException {
        for (String function : List.of(DESTROY_PATIENT, REAPPLY_PATIENT_DESTRUCTION)) {
            String definition =
                    PatientExportCoverageTests.query(function).iterator().next();
            assertThat(definition)
                    .as(function)
                    .contains("public.delete_patient_rows(")
                    .doesNotContain("DELETE FROM");
        }
    }

    private static Set<String> deletedTables() throws SQLException {
        String definition =
                PatientExportCoverageTests.query(DELETE_PATIENT_ROWS).iterator().next();
        Set<String> tables = new TreeSet<>();
        Matcher matcher = DELETE.matcher(definition);
        while (matcher.find()) {
            tables.add(matcher.group(1));
        }
        return tables;
    }
}
