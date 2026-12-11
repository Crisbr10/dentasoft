package app.dentasoft.documents;

import static app.dentasoft.SecurityResponses.assertForbidden;
import static app.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestTokens;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import com.jayway.jsonpath.JsonPath;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The upload of a document through {@code POST /api/v1/clinic/patients/{id}/documents}, with real tokens and the
 * active clinic checked on every request (M05-T02, ADR 0033).
 *
 * <ul>
 *   <li>The type comes from the content: a renamed executable, an SVG or any other type is a 415 and nothing is kept.
 *   <li>Clinical categories only for {@code ODONTOLOGO} and {@code HIGIENISTA}; administrative ones for every role
 *       but {@code FACTURACION}.
 *   <li>The original name is stored encrypted, and never reaches the storage key, the log or an error.
 *   <li>Nothing crosses clinics; a row that cannot be saved leaves its object recorded as an orphan.
 * </ul>
 *
 * <p>Every value is invented.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryDocumentStorage.Configuration.class)
@TestPropertySource(properties = {"dentasoft.documents.max-size=64KB", "dentasoft.documents.uploads-per-minute=1000"})
@ExtendWith(OutputCaptureExtension.class)
class DocumentUploadApiTests {

    private static final String PATIENTS = "/api/v1/clinic/patients";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d0a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d0a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d0a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d0a4");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d0a5");
    private static final UUID DENTIST_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d0b1");
    private static final List<UUID> USERS = List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, DENTIST_B);
    private static final Map<String, UUID> ROLES = Map.of(
            "ADMIN_CLINICA", ADMIN,
            "RECEPCION", RECEPTIONIST,
            "ODONTOLOGO", DENTIST,
            "HIGIENISTA", HYGIENIST,
            "FACTURACION", BILLING);

    /** An invented name with the patient's name in it, unusual enough to be found only if something put it there. */
    private static final String FILE_NAME = "radiografía_Quelonia Inventada.jpg";

    static final byte[] JPEG = content(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01, 0x01);
    static final byte[] PDF =
            "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
    /** A Windows executable: what a {@code .exe} renamed as {@code .pdf} holds. */
    static final byte[] EXE = Arrays.copyOf(content('M', 'Z', 0x90, 0x00, 0x03, 0x00, 0x00, 0x00, 0x04), 512);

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
        IdentityTestDatabase.insertMembership(CLINIC_A, BILLING, ClinicRole.FACTURACION, true);
        IdentityTestDatabase.insertMembership(CLINIC_B, DENTIST_B, ClinicRole.ODONTOLOGO, true);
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
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @Test
    void aDentistUploadsARadiographPendingItsScan(CapturedOutput output) throws SQLException {
        String patient = newPatient();

        MvcTestResult result = upload(DENTIST, CLINIC_A, patient, "RADIOGRAPH", FILE_NAME, JPEG);

        assertThat(result).hasStatus(HttpStatus.CREATED);
        String id = JsonPath.read(body(result), "$.id");
        assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION))
                .isEqualTo(PATIENTS + "/" + patient + "/documents/" + id);
        assertThat(result)
                .bodyJson()
                .extractingPath("$")
                .asMap()
                .containsEntry("patientId", patient)
                .containsEntry("category", "RADIOGRAPH")
                .containsEntry("originalName", FILE_NAME)
                .containsEntry("mediaType", "image/jpeg")
                .containsEntry("sizeBytes", JPEG.length)
                .containsEntry("sha256", InMemoryDocumentStorage.sha256(JPEG))
                .containsEntry("scanStatus", "PENDING_SCAN")
                .containsEntry("createdBy", DENTIST.toString());

        // The content is under {clinic}/patients/{patient}/{content_id}: identifiers only.
        StoredRow row = storedRow(UUID.fromString(id));
        StorageKey key = storage.objects().keySet().iterator().next();
        assertThat(key.value()).isEqualTo(CLINIC_A + "/patients/" + patient + "/" + row.contentId());
        assertThat(storage.objects().get(key).content()).isEqualTo(JPEG);
        assertThat(storage.objects().get(key).contentType()).isEqualTo("image/jpeg");

        // The original name is encrypted in the database, and never logged.
        assertThat(row.originalName()).startsWith("v1:").doesNotContain("Quelonia");
        assertThat(output.getAll()).doesNotContain("Quelonia");
    }

    @Test
    void aPdfIsAcceptedByItsContent() {
        MvcTestResult result = upload(RECEPTIONIST, CLINIC_A, newPatient(), "CONSENT", "consentimiento.jpg", PDF);

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).bodyJson().extractingPath("$.mediaType").isEqualTo("application/pdf");
    }

    /** Criterion of M05-T02: «Un fichero renombrado (.exe como .pdf) se rechaza». */
    @Test
    void anExecutableRenamedAsAPdfIsRejected() throws SQLException {
        String patient = newPatient();

        MvcTestResult result = upload(DENTIST, CLINIC_A, patient, "REPORT", "informe.pdf", EXE);

        assertThat(result).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(body(result)).contains("Tipo de fichero no admitido");
        assertNothingKept();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>",
                "GIF89a",
                "texto que dice ser una imagen"
            })
    void anyOtherTypeIsRejected(String content) throws SQLException {
        MvcTestResult result =
                upload(DENTIST, CLINIC_A, newPatient(), "PHOTO", "foto.png", content.getBytes(StandardCharsets.UTF_8));

        assertThat(result).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertNothingKept();
    }

    /** The body is the raw file: any other declared type is refused, and never used to decide the type. */
    @Test
    void theBodyMustBeDeclaredAsOctetStream() throws SQLException {
        MvcTestResult result = mvc.post()
                .uri(documentsPath(newPatient()) + "?category=RADIOGRAPH")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(DENTIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .header("X-File-Name", "radiografia.jpg")
                .contentType(MediaType.IMAGE_JPEG)
                .content(JPEG)
                .exchange();

        assertThat(result).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertNothingKept();
    }

    @Test
    void anEmptyFileIsRejected() throws SQLException {
        assertThat(upload(DENTIST, CLINIC_A, newPatient(), "PHOTO", "foto.jpg", new byte[0]))
                .hasStatus(HttpStatus.BAD_REQUEST);
        assertNothingKept();
    }

    @Test
    void aFileOverTheLimitIsRejectedBeforeReadingIt() throws SQLException {
        byte[] large = Arrays.copyOf(JPEG, 64 * 1024 + 1);

        MvcTestResult result = upload(DENTIST, CLINIC_A, newPatient(), "PHOTO", "foto.jpg", large);

        assertThat(result).hasStatus(HttpStatus.CONTENT_TOO_LARGE);
        assertNothingKept();
    }

    @Test
    void aFileAtTheLimitIsAccepted() {
        byte[] atLimit = Arrays.copyOf(JPEG, 64 * 1024);

        assertThat(upload(DENTIST, CLINIC_A, newPatient(), "PHOTO", "foto.jpg", atLimit))
                .hasStatus(HttpStatus.CREATED);
    }

    /** Never repeats the name it got: it can hold the patient's name. */
    @ParameterizedTest
    @ValueSource(strings = {"", " ", "../Quelonia.jpg", "carpeta\\Quelonia.jpg", "Quelonia\u0000.jpg", "%E0%A4%A"})
    void anInvalidFileNameIsRejected(String name) throws SQLException {
        MvcTestResult result = mvc.post()
                .uri(documentsPath(newPatient()) + "?category=PHOTO")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(DENTIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .header("X-File-Name", name.startsWith("%") ? name : encoded(name))
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(JPEG)
                .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(body(result)).doesNotContain("Quelonia");
        assertNothingKept();
    }

    /** Accents and characters outside Latin-1 travel as percent-encoded UTF-8 and are kept as they were. */
    @ParameterizedTest
    @ValueSource(strings = {"Radiografía Muñoz 1.jpg", "informe-😀.pdf"})
    void aFileNameIsKeptAsTheUserNamedIt(String name) {
        MvcTestResult result = upload(DENTIST, CLINIC_A, newPatient(), "PHOTO", name, JPEG);

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).bodyJson().extractingPath("$.originalName").isEqualTo(name);
    }

    /** {@code encodeURIComponent} leaves these characters as they are, so they arrive without escapes. */
    @Test
    void theUnreservedCharactersNeedNoEscape() {
        String name = "Informe_(1)!~*'-final.jpg";

        MvcTestResult result = uploadWithHeader(newPatient(), name);

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).bodyJson().extractingPath("$.originalName").isEqualTo(name);
    }

    /** Any escape is decoded, also of a character that needs none, and an escaped {@code %} is kept as it is. */
    @ParameterizedTest
    @CsvSource({"%41.jpg, A.jpg", "a%25b.jpg, a%b.jpg"})
    void everyEscapeIsDecoded(String header, String name) {
        MvcTestResult result = uploadWithHeader(newPatient(), header);

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).bodyJson().extractingPath("$.originalName").isEqualTo(name);
    }

    /** The limit counts the decoded characters, not the escapes: an accent takes six of them in the header. */
    @Test
    void theLimitCountsDecodedCharacters() throws SQLException {
        String patient = newPatient();

        assertThat(upload(DENTIST, CLINIC_A, patient, "PHOTO", "ñ".repeat(251) + ".jpg", JPEG))
                .hasStatus(HttpStatus.CREATED);
        assertThat(upload(DENTIST, CLINIC_A, patient, "PHOTO", "ñ".repeat(252) + ".jpg", JPEG))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    /**
     * Only what {@code encodeURIComponent} writes is decoded: escapes that are not UTF-8 (a byte out of range, a
     * truncated sequence, a surrogate, an overlong form) and characters that should have been escaped are rejected,
     * never replaced or guessed.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "%FF.jpg",
                "Radiograf%C3.jpg",
                "%ED%A0%80.pdf",
                "%C0%AF.jpg",
                "Radiografía.jpg",
                "radiografia 1.jpg",
                "radiografia+1.jpg",
                "%2",
                "%zz.jpg",
                "radiografia%",
                "radiografia%4",
                "%2F.pdf",
                "%5C.pdf",
                "%00.pdf",
                "%2E",
                "%2E%2E",
                "%20%20"
            })
    void aFileNameThatIsNotEncodedAsUtf8IsRejected(String header) throws SQLException {
        MvcTestResult result = uploadWithHeader(newPatient(), header);

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(body(result)).doesNotContain("radiograf").doesNotContain("Radiograf");
        assertNothingKept();
    }

    @Test
    void aFileNameIsAtMost255Characters() throws SQLException {
        String patient = newPatient();

        assertThat(upload(DENTIST, CLINIC_A, patient, "PHOTO", "a".repeat(251) + ".jpg", JPEG))
                .hasStatus(HttpStatus.CREATED);
        assertThat(upload(DENTIST, CLINIC_A, patient, "PHOTO", "a".repeat(252) + ".jpg", JPEG))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void theFileNameIsRequired() throws SQLException {
        MvcTestResult result = mvc.post()
                .uri(documentsPath(newPatient()) + "?category=PHOTO")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(DENTIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(JPEG)
                .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertNothingKept();
    }

    @Test
    void invoicesAreNotACategory() throws SQLException {
        assertThat(upload(RECEPTIONIST, CLINIC_A, newPatient(), "INVOICE", "factura.pdf", PDF))
                .hasStatus(HttpStatus.BAD_REQUEST);
        assertNothingKept();
    }

    // Who uploads what

    @ParameterizedTest
    @ValueSource(strings = {"ODONTOLOGO", "HIGIENISTA"})
    void clinicalRolesUploadClinicalDocuments(String role) {
        String patient = newPatient();
        for (String category : List.of("RADIOGRAPH", "PHOTO", "REPORT", "OTHER")) {
            assertThat(upload(ROLES.get(role), CLINIC_A, patient, category, "clinico.jpg", JPEG))
                    .as(category)
                    .hasStatus(HttpStatus.CREATED);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA", "RECEPCION", "FACTURACION"})
    void otherRolesNeverUploadClinicalDocuments(String role) throws SQLException {
        String patient = newPatient();
        for (String category : List.of("RADIOGRAPH", "PHOTO", "REPORT", "OTHER")) {
            assertForbidden(upload(ROLES.get(role), CLINIC_A, patient, category, "clinico.jpg", JPEG));
        }
        assertNothingKept();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA", "RECEPCION", "ODONTOLOGO", "HIGIENISTA"})
    void administrativeDocumentsAreUploadedByEveryRoleButBilling(String role) {
        String patient = newPatient();
        for (String category : List.of("CONSENT", "QUOTE")) {
            assertThat(upload(ROLES.get(role), CLINIC_A, patient, category, "administrativo.pdf", PDF))
                    .as(category)
                    .hasStatus(HttpStatus.CREATED);
        }
    }

    @Test
    void billingNeverUploads() throws SQLException {
        assertForbidden(upload(BILLING, CLINIC_A, newPatient(), "CONSENT", "consentimiento.pdf", PDF));
        assertNothingKept();
    }

    @Test
    void anonymousRequestsAreRejected() throws SQLException {
        MvcTestResult result = mvc.post()
                .uri(documentsPath(newPatient()) + "?category=CONSENT")
                .header("X-File-Name", "consentimiento.pdf")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(PDF)
                .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertNothingKept();
    }

    // Clinics and patients

    /** Clinic B's dentist, in clinic B, cannot upload for a patient of clinic A: not found, nothing kept. */
    @Test
    void aPatientOfAnotherClinicIsNotFound() throws SQLException {
        String patientOfA = newPatient();

        assertThat(upload(DENTIST_B, CLINIC_B, patientOfA, "RADIOGRAPH", "radiografia.jpg", JPEG))
                .hasStatus(HttpStatus.NOT_FOUND);
        // Nor in clinic A, of which they are not a member.
        assertForbidden(upload(DENTIST_B, CLINIC_A, patientOfA, "RADIOGRAPH", "radiografia.jpg", JPEG));
        assertNothingKept();
    }

    @Test
    void aDeactivatedPatientGetsNoNewDocuments() throws SQLException {
        String patient = newPatient();
        assertThat(mvc.post()
                        .uri(PATIENTS + "/" + patient + "/deactivation")
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                TestTokens.token(RECEPTIONIST).bearer())
                        .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"DUPLICATE\"}")
                        .exchange())
                .hasStatus2xxSuccessful();

        assertThat(upload(DENTIST, CLINIC_A, patient, "RADIOGRAPH", "radiografia.jpg", JPEG))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertNothingKept();
    }

    // The row after the content

    /**
     * If the row cannot be saved once the content is stored (here, another row already takes its content_id), the
     * object is recorded for the physical deletion.
     */
    @Test
    void anObjectWhoseRowFailsIsRecordedAsAnOrphan() throws SQLException {
        String patient = newPatient();
        storage.afterStore(key -> insertRowWithContentId(key.patientId(), key.documentId()));

        MvcTestResult result = upload(DENTIST, CLINIC_A, patient, "RADIOGRAPH", FILE_NAME, JPEG);

        assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(400);
        StorageKey key = storage.objects().keySet().iterator().next();
        assertThat(orphans()).containsExactly(key.value() + "|DOCUMENT_NOT_SAVED");
        assertThat(body(result)).doesNotContain("Quelonia");
    }

    private MvcTestResult upload(UUID user, UUID clinic, String patient, String category, String name, byte[] content) {
        return mvc.post()
                .uri(documentsPath(patient) + "?category=" + category)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .header("X-File-Name", encoded(name))
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(content)
                .exchange();
    }

    /** A dentist's photo upload with this exact {@code X-File-Name} value, not encoded here. */
    private MvcTestResult uploadWithHeader(String patient, String header) {
        return mvc.post()
                .uri(documentsPath(patient) + "?category=PHOTO")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(DENTIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .header("X-File-Name", header)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(JPEG)
                .exchange();
    }

    /** As {@code encodeURIComponent} writes it. */
    private static String encoded(String name) {
        return URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String newPatient() {
        MvcTestResult created = mvc.post()
                .uri(PATIENTS)
                .header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.token(RECEPTIONIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"givenName\":\"Ana\",\"familyName\":\"Prueba\"}")
                .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(created), "$.id");
    }

    private static String documentsPath(String patient) {
        return PATIENTS + "/" + patient + "/documents";
    }

    private void assertNothingKept() throws SQLException {
        assertThat(storage.objects()).isEmpty();
        assertThat(TenancyTestDatabase.countRows("document", CLINIC_A)).isZero();
        assertThat(TenancyTestDatabase.countRows("document", CLINIC_B)).isZero();
        assertThat(orphans()).isEmpty();
    }

    private record StoredRow(UUID contentId, String originalName) {}

    private static StoredRow storedRow(UUID id) throws SQLException {
        try (Connection connection = inClinicA();
                PreparedStatement statement =
                        connection.prepareStatement("SELECT content_id, original_name FROM document WHERE id = ?")) {
            statement.setObject(1, id);
            try (ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                return new StoredRow(result.getObject(1, UUID.class), result.getString(2));
            }
        }
    }

    private static List<String> orphans() throws SQLException {
        List<String> orphans = new ArrayList<>();
        try (Connection connection = inClinicA();
                PreparedStatement statement =
                        connection.prepareStatement("SELECT storage_key || '|' || reason FROM storage_orphan");
                ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                orphans.add(result.getString(1));
            }
        }
        return orphans;
    }

    /** A document of clinic A that already takes {@code contentId}, committed in a transaction of its own. */
    private static void insertRowWithContentId(UUID patient, UUID contentId) {
        try (Connection connection = inClinicA();
                PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO document (id, tenant_id, patient_id, category, content_id, original_name,"
                                + " media_type, size_bytes, sha256, scan_status, next_scan_at, created_at,"
                                + " updated_at) VALUES (gen_random_uuid(), ?, ?, 'PHOTO', ?, 'v1:AAAA', 'image/jpeg',"
                                + " 1, repeat('0', 64), 'PENDING_SCAN', now(), now(), now())")) {
            statement.setObject(1, CLINIC_A);
            statement.setObject(2, patient);
            statement.setObject(3, contentId);
            statement.executeUpdate();
            connection.commit();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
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

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] content(int... values) {
        byte[] bytes = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            bytes[i] = (byte) values[i];
        }
        return bytes;
    }
}
