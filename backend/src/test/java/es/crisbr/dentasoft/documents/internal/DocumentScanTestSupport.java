package es.crisbr.dentasoft.documents.internal;

import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsOwner;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.TestTokens;
import es.crisbr.dentasoft.documents.InMemoryDocumentStorage;
import es.crisbr.dentasoft.identity.ClinicRole;
import es.crisbr.dentasoft.identity.IdentityTestDatabase;
import es.crisbr.dentasoft.shared.ApiSecurity;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import java.io.UnsupportedEncodingException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** A clinic with a dentist, uploads through the API and the stored scan of a document, for the scan tests. */
abstract class DocumentScanTestSupport {

    static final UUID CLINIC_A = TestData.CLINIC_A.id();
    static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d5a1");

    @Autowired
    MockMvcTester mvc;

    @Autowired
    InMemoryDocumentStorage storage;

    @Autowired
    DocumentScans scans;

    /** The scan of a document as stored. */
    record StoredScan(
            String status,
            int attempts,
            @Nullable Instant nextScanAt,
            @Nullable Instant scannedAt,
            @Nullable String signature) {}

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinic(TestData.CLINIC_A, "ACTIVE");
        IdentityTestDatabase.insertUser(DENTIST);
        IdentityTestDatabase.insertMembership(CLINIC_A, DENTIST, ClinicRole.ODONTOLOGO, true);
        storage.clear();
    }

    @AfterEach
    void deleteData() throws SQLException {
        storage.clear();
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "storage_orphan",
                "document",
                "patient_contact",
                "patient_status_change",
                "patient",
                "patient_record_counter",
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(List.of(DENTIST));
    }

    /** Uploads {@code content} as a report of a new patient and returns the document's id. */
    UUID upload(byte[] content) {
        MvcTestResult result = mvc.post()
                .uri("/api/v1/clinic/patients/" + newPatient() + "/documents?category=REPORT")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(DENTIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .header("X-File-Name", "informe.pdf")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(content)
                .exchange();
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return UUID.fromString(JsonPath.read(body(result), "$.id"));
    }

    private String newPatient() {
        MvcTestResult created = mvc.post()
                .uri("/api/v1/clinic/patients")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(DENTIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"givenName\":\"Ana\",\"familyName\":\"Prueba\"}")
                .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(created), "$.id");
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static StoredScan scanOf(UUID document) throws SQLException {
        try (Connection connection = inClinicA(connectAsApplication());
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT scan_status, scan_attempts, next_scan_at, scanned_at, scan_signature"
                                + " FROM document WHERE id = ?")) {
            statement.setObject(1, document);
            try (ResultSet row = statement.executeQuery()) {
                assertThat(row.next()).isTrue();
                return new StoredScan(
                        row.getString(1), row.getInt(2), instant(row, 3), instant(row, 4), row.getString(5));
            }
        }
    }

    /** Moves the upload and the next try of {@code document} back in time, as the owner (the application cannot). */
    static void backdate(UUID document, String interval) throws SQLException {
        try (Connection connection = inClinicA(connectAsOwner());
                PreparedStatement statement =
                        connection.prepareStatement("UPDATE document SET created_at = created_at - ?::interval,"
                                + " next_scan_at = next_scan_at - ?::interval WHERE id = ?")) {
            statement.setString(1, interval);
            statement.setString(2, interval);
            statement.setObject(3, document);
            assertThat(statement.executeUpdate()).isOne();
            connection.commit();
        }
    }

    private static @Nullable Instant instant(ResultSet row, int column) throws SQLException {
        java.time.OffsetDateTime value = row.getObject(column, java.time.OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static Connection inClinicA(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
            statement.setString(1, CLINIC_A.toString());
            statement.execute();
        }
        return connection;
    }
}
