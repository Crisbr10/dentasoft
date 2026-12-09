package es.crisbr.dentasoft.documents;

import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What the database itself guarantees for documents (V025, ADR 0033), whatever the application does: what was
 * uploaded never changes, a final scan status is never left, documents are never deleted and the lists are closed.
 */
@IntegrationTest
class DocumentDatabaseTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID PATIENT = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000d0c01");
    private static final String ENCRYPTED = "v1:AAAA";

    private static final String INSUFFICIENT_PRIVILEGE = "42501";
    private static final String CHECK_VIOLATION = "23514";

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        update("INSERT INTO patient (id, tenant_id, record_number, given_name, family_name, name_search, created_at,"
                + " updated_at)"
                + " VALUES ('" + PATIENT + "', '" + CLINIC_A
                + "', 1, 'Paciente', 'Prueba', 'paciente prueba', now(), now())");
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("storage_orphan", "document", "patient"));
    }

    @Test
    void whatWasUploadedNeverChanges() throws SQLException {
        insertDocument("PENDING_SCAN");

        for (String change : List.of(
                "patient_id = patient_id",
                "category = 'PHOTO'",
                "content_id = gen_random_uuid()",
                "original_name = '" + ENCRYPTED + "'",
                "media_type = 'image/png'",
                "size_bytes = 2",
                "sha256 = repeat('1', 64)",
                "created_at = now()",
                "created_by = NULL")) {
            assertRejected(INSUFFICIENT_PRIVILEGE, "UPDATE document SET " + change);
        }
    }

    @Test
    void documentsAndOrphansAreNeverDeletedAndOrphansNeverChange() throws SQLException {
        insertDocument("PENDING_SCAN");
        update("INSERT INTO storage_orphan (id, tenant_id, storage_key, reason, created_at, updated_at) VALUES"
                + " (gen_random_uuid(), '" + CLINIC_A + "', '" + CLINIC_A + "/patients/" + PATIENT + "/"
                + UUID.randomUUID() + "', 'DOCUMENT_NOT_SAVED', now(), now())");

        assertRejected(INSUFFICIENT_PRIVILEGE, "DELETE FROM document");
        assertRejected(INSUFFICIENT_PRIVILEGE, "DELETE FROM storage_orphan");
        assertRejected(INSUFFICIENT_PRIVILEGE, "UPDATE storage_orphan SET reason = 'DOCUMENT_NOT_SAVED'");
    }

    @Test
    void aPendingDocumentGetsItsResult() throws SQLException {
        insertDocument("PENDING_SCAN");

        assertThat(update("UPDATE document SET scan_status = 'CLEAN', next_scan_at = NULL, scanned_at = now(),"
                        + " scan_attempts = 1"))
                .isOne();
    }

    /** Nothing found or not checked is ever turned into clean, and a clean document never goes back. */
    @ParameterizedTest
    @ValueSource(strings = {"CLEAN", "INFECTED", "SCAN_FAILED"})
    void aFinalScanStatusIsNeverLeft(String status) throws SQLException {
        insertDocument(status);

        for (String other : List.of("CLEAN", "INFECTED", "SCAN_FAILED")) {
            if (!other.equals(status)) {
                assertRejected(CHECK_VIOLATION, "UPDATE document SET scan_status = '" + other + "'");
            }
        }
        assertRejected(
                CHECK_VIOLATION,
                "UPDATE document SET scan_status = 'PENDING_SCAN', scanned_at = NULL, next_scan_at = now()");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "category = 'INVOICE'",
                "media_type = 'image/svg+xml'",
                "original_name = 'radiografia.jpg'",
                "size_bytes = 0",
                "sha256 = 'abc'",
                "scan_status = 'UNKNOWN'",
                "next_scan_at = NULL",
                "scanned_at = now()",
                "scan_signature = 'Eicar-Test-Signature'",
                "deletion_reason = 'OTHER', deleted_at = now()",
                "deleted_at = now()"
            })
    void theListsAreClosedAndTheStatusConsistent(String values) {
        String columns = values.replaceAll(" = [^,]+", "").replace(", ", ",");
        String placeholders = values.replaceAll("[a-z_0-9]+ = ", "");
        assertThatExceptionOfType(SQLException.class)
                .isThrownBy(() -> insertDocumentWith(columns, placeholders))
                .satisfies(error -> assertThat(error.getSQLState()).as(values).isEqualTo(CHECK_VIOLATION));
    }

    private static void insertDocument(String status) throws SQLException {
        boolean pending = status.equals("PENDING_SCAN");
        insertDocumentWith(
                "scan_status,next_scan_at,scanned_at",
                "'" + status + "', " + (pending ? "now(), NULL" : "NULL, now()"));
    }

    /** A valid pending document, with {@code columns} set to {@code values} instead. */
    private static void insertDocumentWith(String columns, String values) throws SQLException {
        List<String> names = List.of(columns.split(","));
        StringBuilder sql = new StringBuilder("INSERT INTO document (id, tenant_id, patient_id, content_id, ");
        StringBuilder row = new StringBuilder(
                "VALUES (gen_random_uuid(), '" + CLINIC_A + "', '" + PATIENT + "', gen_random_uuid(), ");
        String[][] defaults = {
            {"category", "'RADIOGRAPH'"},
            {"original_name", "'" + ENCRYPTED + "'"},
            {"media_type", "'image/jpeg'"},
            {"size_bytes", "1"},
            {"sha256", "repeat('0', 64)"},
            {"scan_status", "'PENDING_SCAN'"},
            {"next_scan_at", "now()"},
            {"scanned_at", "NULL"}
        };
        for (String[] column : defaults) {
            if (!names.contains(column[0])) {
                sql.append(column[0]).append(", ");
                row.append(column[1]).append(", ");
            }
        }
        sql.append(String.join(", ", names)).append(", created_at, updated_at) ");
        row.append(values).append(", now(), now())");
        update(sql.toString() + row);
    }

    private static int update(String sql) throws SQLException {
        try (Connection connection = inClinicA();
                Statement statement = connection.createStatement()) {
            int rows = statement.executeUpdate(sql);
            connection.commit();
            return rows;
        }
    }

    private static void assertRejected(String sqlState, String sql) {
        assertThatExceptionOfType(SQLException.class)
                .isThrownBy(() -> update(sql))
                .satisfies(error -> assertThat(error.getSQLState()).as(sql).isEqualTo(sqlState));
    }

    /** A transaction of the application in clinic A, as the application opens one ({@code set_config(…, true)}). */
    private static Connection inClinicA() throws SQLException {
        Connection connection = connectAsApplication();
        connection.setAutoCommit(false);
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
            statement.setString(1, CLINIC_A.toString());
            statement.execute();
        }
        return connection;
    }
}
