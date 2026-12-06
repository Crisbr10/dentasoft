package es.crisbr.dentasoft.patients;

import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestPostgresConfiguration;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The patient data export covers every table with a patient's data (M04-T05, ADR 0029): a new table with a {@code
 * patient_id}, or one that references such a table, fails here until some {@link PatientDataExportSection} declares
 * it. The tables are read from the migrated schema, never from a list kept by hand.
 */
@IntegrationTest
class PatientExportCoverageTests {

    /**
     * {@code patient}, every base table of the public schema with a {@code patient_id} column, and, again and again,
     * every table with a foreign key to one of them, such as the versions of a medical history.
     */
    private static final String PATIENT_TABLES = """
            WITH RECURSIVE patient_tables(name) AS (
                SELECT name FROM (
                    SELECT 'patient'::text AS name
                    UNION
                    SELECT c.table_name::text
                    FROM information_schema.columns c
                    JOIN information_schema.tables t
                      ON t.table_schema = c.table_schema AND t.table_name = c.table_name
                    WHERE c.table_schema = 'public' AND c.column_name = 'patient_id' AND t.table_type = 'BASE TABLE'
                ) seed
                UNION
                SELECT child.relname::text
                FROM pg_constraint fk
                JOIN pg_class child ON child.oid = fk.conrelid
                JOIN pg_class parent ON parent.oid = fk.confrelid
                JOIN patient_tables known ON known.name = parent.relname::text
                WHERE fk.contype = 'f' AND child.relnamespace = 'public'::regnamespace
            )
            SELECT name FROM patient_tables
            """;

    private static final String PUBLIC_TABLES =
            "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'"
                    + " AND table_type = 'BASE TABLE'";

    @Autowired
    private List<PatientDataExportSection> sections;

    @Test
    void everyTableWithAPatientsDataIsExported() throws SQLException {
        Set<String> covered =
                sections.stream().flatMap(section -> section.tables().stream()).collect(Collectors.toSet());

        Set<String> patientTables = query(PATIENT_TABLES);

        // Today's tables: if this list grows, a section must cover the new one.
        assertThat(patientTables)
                .contains(
                        "patient",
                        "patient_contact",
                        "medical_history",
                        "medical_history_version",
                        "allergy",
                        "allergy_version",
                        "consent_record",
                        "patient_status_change");
        assertThat(covered)
                .as("tables with a patient's data that no PatientDataExportSection covers")
                .containsAll(patientTables);
    }

    /** A section never declares a table that does not exist: a typo would cover nothing. */
    @Test
    void sectionsDeclareExistingTablesAndUniqueNames() throws SQLException {
        Set<String> tables = query(PUBLIC_TABLES);

        assertThat(sections)
                .allSatisfy(section -> assertThat(tables).as(section.name()).containsAll(section.tables()));
        assertThat(sections.stream().map(PatientDataExportSection::name)).doesNotHaveDuplicates();
    }

    private static Set<String> query(String sql) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                PreparedStatement statement = connection.prepareStatement(sql);
                ResultSet rows = statement.executeQuery()) {
            Set<String> names = new TreeSet<>();
            while (rows.next()) {
                names.add(rows.getString(1));
            }
            return names;
        }
    }
}
