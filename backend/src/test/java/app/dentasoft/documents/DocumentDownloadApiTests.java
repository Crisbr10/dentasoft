package app.dentasoft.documents;

import static app.dentasoft.SecurityResponses.assertForbidden;
import static app.dentasoft.TestPostgresConfiguration.connectAsOwner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestTokens;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import com.jayway.jsonpath.JsonPath;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The signed download URLs of a patient's documents (M05-T03, ADR 0034): only a clean document the user may see, of
 * the active clinic, gets one; its name is neutral; each one issued is audited. Whether the URL works, and stops
 * working once expired, is {@code S3DocumentStorageTests} and {@code StorageRelayTests}, against SeaweedFS.
 *
 * <p>Every value is invented.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryDocumentStorage.Configuration.class)
class DocumentDownloadApiTests {

    private static final String PATIENTS = "/api/v1/clinic/patients";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d7a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d7a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d7a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d7a4");
    private static final UUID DENTIST_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d7b1");
    private static final List<UUID> USERS = List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, DENTIST_B);

    /** The original name holds the patient's name, as a real one might: it must never reach the URL. */
    private static final String ORIGINAL_NAME = "radiografía de Eulalia Prueba.pdf";

    private static final byte[] PDF =
            "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private InMemoryDocumentStorage storage;

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinic(TestData.CLINIC_A, "ACTIVE");
        TenancyTestDatabase.insertClinic(TestData.CLINIC_B, "ACTIVE");
        for (UUID user : USERS) {
            IdentityTestDatabase.insertUser(user);
        }
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, RECEPTIONIST, ClinicRole.RECEPCION, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, DENTIST, ClinicRole.ODONTOLOGO, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, HYGIENIST, ClinicRole.HIGIENISTA, true);
        IdentityTestDatabase.insertMembership(CLINIC_B, DENTIST_B, ClinicRole.ODONTOLOGO, true);
        storage.clear();
    }

    /** What a test of downloads writes, in the order it can be deleted. */
    static final List<String> TABLES = List.of(
            "storage_orphan",
            "document",
            "patient_contact",
            "patient_status_change",
            "patient",
            "patient_record_counter",
            "clinic_membership");

    @AfterEach
    void deleteData() throws SQLException {
        storage.clear();
        TenancyTestDatabase.deleteClinicsAnd(TABLES);
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @Test
    void aCleanDocumentGetsAShortLivedUrlUnderANeutralName() throws Exception {
        String patient = newPatient(CLINIC_A, DENTIST);
        // CLINIC_A has no time zone of its own, so it is Madrid's. Its day before and after: a run may cross midnight.
        String before = LocalDate.now(ZoneId.of("Europe/Madrid")).toString();
        UUID radiograph = clean(upload(DENTIST, CLINIC_A, patient, "RADIOGRAPH"));

        MvcTestResult result = issue(DENTIST, CLINIC_A, patient, radiograph, null);

        assertThat(result).hasStatus(HttpStatus.OK);
        String body = body(result);
        assertThat(JsonPath.<String>read(body, "$.url")).startsWith("https://s3.dentasoft.test/" + CLINIC_A + "/");
        assertThat(Instant.parse(JsonPath.read(body, "$.expiresAt"))).isAfter(Instant.now());
        assertThat(body).doesNotContain("Eulalia", "Prueba", "radiografía");
        // Named by its category and the day it was uploaded in the clinic's time zone, never by its original name;
        // a file to save unless asked otherwise.
        String after = LocalDate.now(ZoneId.of("Europe/Madrid")).toString();
        assertThat(storage.signed()).singleElement().satisfies(signed -> {
            assertThat(signed.downloadName()).isIn("radiografia-" + before + ".pdf", "radiografia-" + after + ".pdf");
            assertThat(signed.contentType()).isEqualTo("application/pdf");
            assertThat(signed.disposition()).isEqualTo(DownloadDisposition.ATTACHMENT);
            assertThat(signed.key().clinicId()).isEqualTo(CLINIC_A);
        });
    }

    @Test
    void theViewerAsksForAnInlineUrl() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID report = clean(upload(DENTIST, CLINIC_A, patient, "REPORT"));

        assertThat(issue(DENTIST, CLINIC_A, patient, report, "INLINE")).hasStatus(HttpStatus.OK);

        assertThat(storage.signed())
                .extracting(InMemoryDocumentStorage.Signed::disposition, InMemoryDocumentStorage.Signed::lifetime)
                .containsExactly(tuple(DownloadDisposition.INLINE, DownloadUrlLifetime.DEFAULT));
    }

    @Test
    void thePdfViewerAsksForTheLongestLifetime() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID report = clean(upload(DENTIST, CLINIC_A, patient, "REPORT"));

        assertThat(issue(DENTIST, CLINIC_A, patient, report, "INLINE&lifetime=MAXIMUM"))
                .hasStatus(HttpStatus.OK);

        assertThat(storage.signed())
                .extracting(InMemoryDocumentStorage.Signed::disposition, InMemoryDocumentStorage.Signed::lifetime)
                .containsExactly(tuple(DownloadDisposition.INLINE, DownloadUrlLifetime.MAXIMUM));
    }

    /** A file to save is downloaded at once: only the viewer, which may read a PDF in parts, needs longer. */
    @Test
    void aFileToSaveNeverGetsTheLongestLifetime() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID report = clean(upload(DENTIST, CLINIC_A, patient, "REPORT"));

        MvcTestResult result = issue(DENTIST, CLINIC_A, patient, report, "ATTACHMENT&lifetime=MAXIMUM");
        MvcTestResult byDefault = mvc.post()
                .uri(documentsPath(patient) + "/" + report + "/download-url?lifetime=MAXIMUM")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(DENTIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(byDefault).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(JsonPath.<String>read(body(result), "$.title")).isNotBlank();
        assertThat(body(result)).doesNotContain("MAXIMUM");
        assertThat(storage.signed()).isEmpty();
    }

    /** Every category has a name the storage accepts: letters, digits and '-' only. */
    @ParameterizedTest
    @EnumSource(DocumentCategory.class)
    void everyCategoryHasANeutralName(DocumentCategory category) throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID document = clean(upload(DENTIST, CLINIC_A, patient, category.name()));

        assertThat(issue(DENTIST, CLINIC_A, patient, document, null)).hasStatus(HttpStatus.OK);

        assertThat(storage.signed().getFirst().downloadName()).matches("[a-z]+-\\d{4}-\\d{2}-\\d{2}\\.pdf");
    }

    /** Criterion of M05-T03: «Un usuario de otra clínica no obtiene URL». */
    @Test
    void aUserOfAnotherClinicGetsNoUrl() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, CLINIC_A, patient, "RADIOGRAPH"));

        // From their own clinic, the patient and the document of clinic A do not exist.
        assertThat(issue(DENTIST_B, CLINIC_B, patient, radiograph, null)).hasStatus(HttpStatus.NOT_FOUND);
        // Naming clinic A, they are not a member of it.
        assertForbidden(issue(DENTIST_B, CLINIC_A, patient, radiograph, null));

        assertThat(storage.signed()).isEmpty();
        assertThat(AuditLogDatabase.entries(CLINIC_A, radiograph))
                .filteredOn(entry -> entry.entityType().equals("DOCUMENT_DOWNLOAD_URL"))
                .isEmpty();
    }

    @Test
    void aDocumentOfAnotherPatientGetsNoUrl() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        String other = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, CLINIC_A, patient, "RADIOGRAPH"));

        assertThat(issue(DENTIST, CLINIC_A, other, radiograph, null)).hasStatus(HttpStatus.NOT_FOUND);

        assertThat(storage.signed()).isEmpty();
    }

    /** Quarantine, never clean: the same 404 as a document that does not exist. */
    @ParameterizedTest
    @ValueSource(strings = {"INFECTED", "SCAN_FAILED"})
    void aDocumentInQuarantineGetsNoUrl(String status) throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID document = scanned(upload(DENTIST, CLINIC_A, patient, "REPORT"), status);

        MvcTestResult result = issue(DENTIST, CLINIC_A, patient, document, null);

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(body(result)).doesNotContain("\"url\"", "X-Amz-Signature", "s3.dentasoft.test");
        assertThat(storage.signed()).isEmpty();
    }

    /** Still pending its scan: it is in the list, so the 409 tells nothing new. */
    @Test
    void aDocumentPendingItsScanGetsNoUrl() {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID document = upload(DENTIST, CLINIC_A, patient, "REPORT");

        MvcTestResult result = issue(DENTIST, CLINIC_A, patient, document, null);

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(JsonPath.<String>read(body(result), "$.title")).isEqualTo("Documento pendiente de análisis");
        assertThat(storage.signed()).isEmpty();
    }

    @Test
    void aDeactivatedDocumentGetsNoUrl() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID document = clean(upload(DENTIST, CLINIC_A, patient, "REPORT"));
        assertThat(mvc.post()
                        .uri(documentsPath(patient) + "/" + document + "/deactivation")
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                TestTokens.token(DENTIST).bearer())
                        .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"DUPLICATE\"}")
                        .exchange())
                .hasStatus(HttpStatus.NO_CONTENT);

        assertThat(issue(DENTIST, CLINIC_A, patient, document, null)).hasStatus(HttpStatus.NOT_FOUND);

        assertThat(storage.signed()).isEmpty();
    }

    /** Clinical documents only for the clinical roles, as in the list (M05-T02). */
    @Test
    void eachRoleGetsUrlsOfTheCategoriesItSees() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, CLINIC_A, patient, "RADIOGRAPH"));
        UUID consent = clean(upload(RECEPTIONIST, CLINIC_A, patient, "CONSENT"));

        assertThat(issue(HYGIENIST, CLINIC_A, patient, radiograph, null)).hasStatus(HttpStatus.OK);
        assertThat(issue(RECEPTIONIST, CLINIC_A, patient, radiograph, null)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(issue(ADMIN, CLINIC_A, patient, radiograph, null)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(issue(RECEPTIONIST, CLINIC_A, patient, consent, null)).hasStatus(HttpStatus.OK);

        assertThat(storage.signed()).hasSize(2);
    }

    /** Criterion of M05-T03: each URL issued is in the audit log, by whom and of which document, nothing else. */
    @Test
    void eachUrlIssuedIsAudited() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, CLINIC_A, patient, "RADIOGRAPH"));

        assertThat(issue(DENTIST, CLINIC_A, patient, radiograph, null)).hasStatus(HttpStatus.OK);
        assertThat(issue(HYGIENIST, CLINIC_A, patient, radiograph, "INLINE")).hasStatus(HttpStatus.OK);
        assertThat(issue(RECEPTIONIST, CLINIC_A, patient, radiograph, null)).hasStatus(HttpStatus.NOT_FOUND);

        assertThat(AuditLogDatabase.entries(CLINIC_A, radiograph))
                .filteredOn(entry -> entry.entityType().equals("DOCUMENT_DOWNLOAD_URL"))
                .extracting(StoredEntry::action, StoredEntry::actorId, StoredEntry::outcome, StoredEntry::details)
                .containsExactly(tuple("READ", DENTIST, "SUCCESS", null), tuple("READ", HYGIENIST, "SUCCESS", null));
    }

    // Helpers

    private MvcTestResult issue(UUID user, UUID clinic, String patient, UUID document, String disposition) {
        String query = disposition == null ? "" : "?disposition=" + disposition;
        return mvc.post()
                .uri(documentsPath(patient) + "/" + document + "/download-url" + query)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .exchange();
    }

    private UUID upload(UUID user, UUID clinic, String patient, String category) {
        MvcTestResult result = mvc.post()
                .uri(documentsPath(patient) + "?category=" + category)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .header(
                        "X-File-Name",
                        URLEncoder.encode(ORIGINAL_NAME, StandardCharsets.UTF_8).replace("+", "%20"))
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(PDF)
                .exchange();
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return UUID.fromString(JsonPath.read(body(result), "$.id"));
    }

    private String newPatient(UUID clinic, UUID user) {
        MvcTestResult created = mvc.post()
                .uri(PATIENTS)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"givenName\":\"Eulalia\",\"familyName\":\"Prueba\"}")
                .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(created), "$.id");
    }

    private static String documentsPath(String patient) {
        return PATIENTS + "/" + patient + "/documents";
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static UUID clean(UUID document) throws SQLException {
        return scanned(document, "CLEAN");
    }

    /** Records the scan as the antivirus would have, as the owner: the test has no {@code clamd}. */
    private static UUID scanned(UUID document, String status) throws SQLException {
        try (Connection connection = connectAsOwner()) {
            try (PreparedStatement tenant =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
                tenant.setString(1, CLINIC_A.toString());
                tenant.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE document SET scan_status = ?, scanned_at = now(), next_scan_at = NULL,"
                            + " scan_attempts = scan_attempts + 1 WHERE id = ?")) {
                statement.setString(1, status);
                statement.setObject(2, document);
                assertThat(statement.executeUpdate()).isOne();
            }
        }
        return document;
    }
}
