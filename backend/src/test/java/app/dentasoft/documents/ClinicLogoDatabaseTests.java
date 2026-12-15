package app.dentasoft.documents;

import static app.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.tenancy.TenancyTestDatabase;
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
 * What the database itself guarantees for the clinic's logo (V026, ADR 0036), whatever the application does: what was
 * uploaded never changes, a final status is never left, a clinic has at most one logo being checked and one active,
 * the lists are closed, and a logo can be deleted. Also the logo's keys in {@code storage_orphan}.
 */
@IntegrationTest
class ClinicLogoDatabaseTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();

    private static final String INSUFFICIENT_PRIVILEGE = "42501";
    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";

    private static final String CLEAN = "'CLEAN', NULL, now(), 1, repeat('1', 64)";

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("storage_orphan", "clinic_logo"));
    }

    @Test
    void whatWasUploadedNeverChanges() throws SQLException {
        insertPending();

        for (String change : List.of(
                "content_id = gen_random_uuid()",
                "media_type = 'image/jpeg'",
                "size_bytes = 2",
                "sha256 = repeat('1', 64)",
                "width = 1",
                "height = 1",
                "created_at = now()",
                "created_by = NULL")) {
            assertRejected(INSUFFICIENT_PRIVILEGE, "UPDATE clinic_logo SET " + change);
        }
    }

    @Test
    void aPendingLogoBecomesCleanAndALogoCanBeDeleted() throws SQLException {
        insertPending();

        assertThat(update("UPDATE clinic_logo SET status = 'CLEAN', next_scan_at = NULL, scanned_at = now(),"
                        + " scan_attempts = 1, clean_size_bytes = 1, clean_sha256 = repeat('1', 64)"))
                .isOne();
        assertThat(update("DELETE FROM clinic_logo")).isOne();
    }

    /** Nothing found, not checked or not decoded is ever turned into clean, and a clean logo never goes back. */
    @ParameterizedTest
    @ValueSource(strings = {"CLEAN", "INFECTED", "SCAN_FAILED", "INVALID_IMAGE"})
    void aFinalStatusIsNeverLeft(String status) throws SQLException {
        insert(status.equals("CLEAN") ? CLEAN : "'" + status + "', NULL, now(), NULL, NULL");

        for (String other : List.of("CLEAN", "INFECTED", "SCAN_FAILED", "INVALID_IMAGE")) {
            if (!other.equals(status)) {
                assertRejected(
                        CHECK_VIOLATION,
                        "UPDATE clinic_logo SET status = '" + other + "', clean_size_bytes = "
                                + (other.equals("CLEAN")
                                        ? "1, clean_sha256 = repeat('1', 64)"
                                        : "NULL," + " clean_sha256 = NULL"));
            }
        }
        assertRejected(
                CHECK_VIOLATION,
                "UPDATE clinic_logo SET status = 'PENDING_SCAN', scanned_at = NULL, next_scan_at = now(),"
                        + " clean_size_bytes = NULL, clean_sha256 = NULL");
    }

    @Test
    void aClinicHasAtMostOneLogoBeingCheckedAndOneActive() throws SQLException {
        insertPending();
        insert(CLEAN);

        assertRejected(UNIQUE_VIOLATION, insertSql("'PENDING_SCAN', now(), NULL, NULL, NULL", "image/png"));
        assertRejected(UNIQUE_VIOLATION, insertSql(CLEAN, "image/png"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "media_type = 'image/svg+xml'",
                "media_type = 'application/pdf'",
                "size_bytes = 0",
                "sha256 = 'abc'",
                "width = 0",
                "height = -1",
                "status = 'UNKNOWN'",
                "next_scan_at = NULL",
                "scanned_at = now()",
                "scan_signature = 'Eicar-Test-Signature'",
                "clean_size_bytes = 1",
                "clean_sha256 = '1111111111111111111111111111111111111111111111111111111111111111'"
            })
    void theListsAreClosedAndTheStatusConsistent(String values) {
        String columns = values.replaceAll(" = [^,]+", "").replace(", ", ",");
        String placeholders = values.replaceAll("[a-z_0-9]+ = ", "");
        assertThatExceptionOfType(SQLException.class)
                .isThrownBy(() -> insertWith(columns, placeholders))
                .satisfies(error -> assertThat(error.getSQLState()).as(values).isEqualTo(CHECK_VIOLATION));
    }

    @Test
    void aCleanLogoHasItsCopy() {
        assertRejected(CHECK_VIOLATION, insertSql("'CLEAN', NULL, now(), NULL, NULL", "image/png"));
        assertRejected(CHECK_VIOLATION, insertSql("'CLEAN', NULL, now(), 1, NULL", "image/png"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"logo", "logo-uploads"})
    void storageOrphansTakeTheLogosKeys(String folder) throws SQLException {
        assertThat(update(orphanSql(CLINIC_A + "/" + folder + "/" + UUID.randomUUID(), "LOGO_NOT_DELETED")))
                .isOne();
        assertThat(update(orphanSql(CLINIC_A + "/" + folder + "/" + UUID.randomUUID(), "LOGO_NOT_SAVED")))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/logos/",
                "/logo/x/",
                "/logo-upload/",
            })
    void storageOrphansRefuseOtherKeys(String folder) {
        assertRejected(CHECK_VIOLATION, orphanSql(CLINIC_A + folder + UUID.randomUUID(), "LOGO_NOT_DELETED"));
    }

    @Test
    void storageOrphansKeepAClosedListOfReasons() {
        assertRejected(CHECK_VIOLATION, orphanSql(CLINIC_A + "/logo/" + UUID.randomUUID(), "OTHER"));
    }

    private static String orphanSql(String key, String reason) {
        return "INSERT INTO storage_orphan (id, tenant_id, storage_key, reason, created_at, updated_at) VALUES"
                + " (gen_random_uuid(), '" + CLINIC_A + "', '" + key + "', '" + reason + "', now(), now())";
    }

    private static void insertPending() throws SQLException {
        insert("'PENDING_SCAN', now(), NULL, NULL, NULL");
    }

    /** A logo with {@code status, next_scan_at, scanned_at, clean_size_bytes, clean_sha256} set to {@code values}. */
    private static void insert(String values) throws SQLException {
        update(insertSql(values, "image/png"));
    }

    private static String insertSql(String values, String mediaType) {
        return "INSERT INTO clinic_logo (id, tenant_id, content_id, media_type, size_bytes, sha256, width, height,"
                + " status, next_scan_at, scanned_at, clean_size_bytes, clean_sha256, created_at, updated_at)"
                + " VALUES (gen_random_uuid(), '" + CLINIC_A + "', gen_random_uuid(), '" + mediaType
                + "', 1, repeat('0', 64), 10, 10, " + values + ", now(), now())";
    }

    /** A valid pending logo, with {@code columns} set to {@code values} instead. */
    private static void insertWith(String columns, String values) throws SQLException {
        List<String> names = List.of(columns.split(","));
        StringBuilder sql = new StringBuilder("INSERT INTO clinic_logo (id, tenant_id, content_id, ");
        StringBuilder row = new StringBuilder("VALUES (gen_random_uuid(), '" + CLINIC_A + "', gen_random_uuid(), ");
        String[][] defaults = {
            {"media_type", "'image/png'"},
            {"size_bytes", "1"},
            {"sha256", "repeat('0', 64)"},
            {"width", "10"},
            {"height", "10"},
            {"status", "'PENDING_SCAN'"},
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
