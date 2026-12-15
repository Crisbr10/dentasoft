package app.dentasoft.documents;

import static app.dentasoft.SecurityResponses.assertForbidden;
import static app.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestTokens;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import app.dentasoft.documents.internal.InMemoryLogoObjects;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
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
 * The upload and removal of the clinic's logo through {@code /api/v1/clinic/logo}, with real tokens and the active
 * clinic checked on every request (M05-T06, ADR 0036).
 *
 * <ul>
 *   <li>Only {@code ADMIN_CLINICA} uploads and removes it; every member sees its state.
 *   <li>Only a PNG or a JPEG by its content, no larger than allowed in bytes and in pixels: nothing else is kept.
 *   <li>It is stored as uploaded under {@code logo-uploads}, pending its checks; one at a time.
 *   <li>Removing it deletes its rows and its objects, for real; an object that cannot be deleted is an orphan.
 *   <li>Uploading and removing are audited with identifiers only; nothing crosses clinics.
 * </ul>
 *
 * <p>Every image is invented.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryLogoObjects.Configuration.class)
@TestPropertySource(
        properties = {"dentasoft.documents.logo.max-size=64KB", "dentasoft.documents.uploads-per-minute=1000"})
@ExtendWith(OutputCaptureExtension.class)
class ClinicLogoUploadApiTests {

    private static final String LOGO = "/api/v1/clinic/logo";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000106a");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000106b");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000106c");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000106d");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000106e");
    private static final UUID ADMIN_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000106f");
    private static final List<UUID> USERS = List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, ADMIN_B);
    private static final Map<String, UUID> ROLES = Map.of(
            "RECEPCION", RECEPTIONIST,
            "ODONTOLOGO", DENTIST,
            "HIGIENISTA", HYGIENIST,
            "FACTURACION", BILLING);

    private static final byte[] PNG = TestLogos.png(300, 120);

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private InMemoryDocumentStorage storage;

    @Autowired
    private InMemoryLogoObjects deletions;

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
        IdentityTestDatabase.insertMembership(CLINIC_B, ADMIN_B, ClinicRole.ADMIN_CLINICA, true);
        storage.clear();
        deletions.clear();
    }

    @AfterEach
    void deleteData() throws SQLException {
        storage.clear();
        deletions.clear();
        TenancyTestDatabase.deleteClinicsAnd(List.of("storage_orphan", "clinic_logo", "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @Test
    void theAdministratorUploadsALogoPendingItsChecks(CapturedOutput output) throws SQLException {
        MvcTestResult result = upload(ADMIN, CLINIC_A, PNG);

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.active").isNull();
        assertThat(result).bodyJson().extractingPath("$.attempt").isEqualTo("PENDING_SCAN");

        LogoRow row = rows(CLINIC_A).getFirst();
        assertThat(row)
                .extracting(LogoRow::mediaType, LogoRow::sizeBytes, LogoRow::sha256, LogoRow::width, LogoRow::height)
                .containsExactly("image/png", (long) PNG.length, InMemoryDocumentStorage.sha256(PNG), 300, 120);
        // As uploaded, under {clinic}/logo-uploads/{content}: identifiers only, never served.
        StorageKey key = storage.objects().keySet().iterator().next();
        assertThat(key.value()).isEqualTo(CLINIC_A + "/logo-uploads/" + row.contentId());
        assertThat(storage.objects().get(key).content()).isEqualTo(PNG);

        // The upload is audited with identifiers only; the scan that follows may record its own update.
        assertThat(AuditLogDatabase.entries(CLINIC_A, row.id()))
                .first()
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::actorId, StoredEntry::details)
                .containsExactly("CREATE", "CLINIC_LOGO", ADMIN, null);
        assertThat(output.getAll()).contains("Logo " + row.id() + " uploaded as " + key);
    }

    @Test
    void aJpegIsAcceptedByItsContent() throws SQLException {
        assertThat(upload(ADMIN, CLINIC_A, TestLogos.jpeg(40, 30))).hasStatus(HttpStatus.OK);

        assertThat(rows(CLINIC_A)).extracting(LogoRow::mediaType).containsExactly("image/jpeg");
    }

    @Test
    void everyMemberSeesTheState() {
        assertThat(upload(ADMIN, CLINIC_A, PNG)).hasStatus(HttpStatus.OK);

        for (UUID member : List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING)) {
            MvcTestResult state = state(member, CLINIC_A);
            assertThat(state).hasStatus(HttpStatus.OK);
            assertThat(state).bodyJson().extractingPath("$.attempt").isEqualTo("PENDING_SCAN");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"RECEPCION", "ODONTOLOGO", "HIGIENISTA", "FACTURACION"})
    void onlyTheAdministratorUploadsOrRemovesIt(String role) throws SQLException {
        assertForbidden(upload(ROLES.get(role), CLINIC_A, PNG));
        assertNothingKept();

        assertThat(upload(ADMIN, CLINIC_A, PNG)).hasStatus(HttpStatus.OK);
        assertForbidden(remove(ROLES.get(role), CLINIC_A));
        assertThat(rows(CLINIC_A)).hasSize(1);
    }

    @Test
    void anonymousRequestsAreRejected() throws SQLException {
        assertThat(mvc.put()
                        .uri(LOGO)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(PNG)
                        .exchange())
                .hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.delete().uri(LOGO).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        assertNothingKept();
    }

    /** Criterion of M05-T06: «Un fichero que no es una imagen, aunque lo parezca por la extensión, se rechaza». */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>",
                "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n%%EOF\n",
                "GIF89a",
                "texto que dice ser logo.png"
            })
    void whatIsNotAPngOrAJpegIsRejected(String content) throws SQLException {
        MvcTestResult result = upload(ADMIN, CLINIC_A, content.getBytes(StandardCharsets.UTF_8));

        assertThat(result).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Tipo de imagen no admitido");
        assertNothingKept();
    }

    @Test
    void anImageLargerInPixelsThanAllowedIsRejected() throws SQLException {
        MvcTestResult result = upload(ADMIN, CLINIC_A, TestLogos.pngBomb(100_000, 100_000));

        assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.detail")
                .isEqualTo("El logo puede medir como máximo 2000 × 2000 píxeles.");
        assertNothingKept();
    }

    @Test
    void anImageWhoseHeaderCannotBeReadIsRejectedWithAUsefulMessage() throws SQLException {
        byte[] damaged = java.util.Arrays.copyOf(PNG, 20);

        MvcTestResult result = upload(ADMIN, CLINIC_A, damaged);

        assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(result).bodyJson().extractingPath("$.detail").asString().contains("PNG o JPEG en RGB");
        assertNothingKept();
    }

    @Test
    void aFileLargerThanAllowedIsRejected() throws SQLException {
        assertThat(upload(ADMIN, CLINIC_A, new byte[64 * 1024 + 1])).hasStatus(HttpStatus.CONTENT_TOO_LARGE);
        assertNothingKept();
    }

    @Test
    void anEmptyFileIsRejected() throws SQLException {
        assertThat(upload(ADMIN, CLINIC_A, new byte[0])).hasStatus(HttpStatus.BAD_REQUEST);
        assertNothingKept();
    }

    @Test
    void anotherLogoIsNotUploadedWhileOneIsBeingChecked() throws SQLException {
        assertThat(upload(ADMIN, CLINIC_A, PNG)).hasStatus(HttpStatus.OK);

        MvcTestResult second = upload(ADMIN, CLINIC_A, TestLogos.png(10, 10));

        assertThat(second).hasStatus(HttpStatus.CONFLICT);
        assertThat(second).bodyJson().extractingPath("$.title").isEqualTo("Logo en análisis");
        assertThat(rows(CLINIC_A)).hasSize(1);
        assertThat(storage.objects()).hasSize(1);
    }

    /** Another upload saved first, between the check and the insert: the stored file is deleted and it is a 409. */
    @Test
    void aLogoSavedMeanwhileIsAConflictAndTheFileIsDeleted() throws SQLException {
        storage.afterStore(key -> insertPendingRow());

        MvcTestResult result = upload(ADMIN, CLINIC_A, PNG);

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(storage.objects()).isEmpty();
        assertThat(deletions.deleted())
                .extracting(StorageKey::value)
                .singleElement()
                .asString()
                .contains("/logo-uploads/");
        assertThat(orphans()).isEmpty();
    }

    @Test
    void aFileThatCannotBeDeletedAfterAFailedSaveIsRecordedAsAnOrphan() throws SQLException {
        storage.afterStore(key -> insertPendingRow());
        deletions.failing(true);

        assertThat(upload(ADMIN, CLINIC_A, PNG)).hasStatus(HttpStatus.CONFLICT);

        assertThat(orphans())
                .singleElement()
                .asString()
                .contains("/logo-uploads/")
                .endsWith("|LOGO_NOT_SAVED");
    }

    /** A refused upload is shown until the next one, which replaces it and deletes whatever is left of it. */
    @Test
    void aNewUploadReplacesARefusedOne() throws SQLException {
        UUID refused = insertRow("INFECTED");
        UUID refusedContent = rows(CLINIC_A).getFirst().contentId();

        assertThat(upload(ADMIN, CLINIC_A, PNG)).hasStatus(HttpStatus.OK);

        assertThat(deletions.deleted())
                .extracting(StorageKey::value)
                .contains(CLINIC_A + "/logo-uploads/" + refusedContent, CLINIC_A + "/logo/" + refusedContent);

        assertThat(rows(CLINIC_A))
                .extracting(LogoRow::id)
                .doesNotContain(refused)
                .hasSize(1);
        assertThat(AuditLogDatabase.actions(CLINIC_A, refused)).containsExactly("DELETE");
    }

    @Test
    void removingDeletesEveryRowAndObjectForReal() throws SQLException {
        assertThat(upload(ADMIN, CLINIC_A, PNG)).hasStatus(HttpStatus.OK);
        UUID clean = insertRow("CLEAN");
        List<LogoRow> before = rows(CLINIC_A);

        assertThat(remove(ADMIN, CLINIC_A)).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(rows(CLINIC_A)).isEmpty();
        assertThat(storage.objects()).isEmpty();
        List<String> deleted =
                deletions.deleted().stream().map(StorageKey::value).toList();
        for (LogoRow row : before) {
            assertThat(deleted)
                    .contains(CLINIC_A + "/logo-uploads/" + row.contentId(), CLINIC_A + "/logo/" + row.contentId());
        }
        assertThat(AuditLogDatabase.actions(CLINIC_A, clean)).containsExactly("DELETE");
        assertThat(state(DENTIST, CLINIC_A))
                .bodyJson()
                .extractingPath("$.active")
                .isNull();
        assertThat(state(DENTIST, CLINIC_A))
                .bodyJson()
                .extractingPath("$.attempt")
                .isNull();
    }

    @Test
    void removingWithoutALogoIsNotAnError() {
        assertThat(remove(ADMIN, CLINIC_A)).hasStatus(HttpStatus.NO_CONTENT);
    }

    @Test
    void anObjectThatCannotBeDeletedIsRecordedAsAnOrphan() throws SQLException {
        assertThat(upload(ADMIN, CLINIC_A, PNG)).hasStatus(HttpStatus.OK);
        UUID content = rows(CLINIC_A).getFirst().contentId();
        deletions.failing(true);

        assertThat(remove(ADMIN, CLINIC_A)).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(rows(CLINIC_A)).isEmpty();
        assertThat(orphans())
                .containsExactlyInAnyOrder(
                        CLINIC_A + "/logo-uploads/" + content + "|LOGO_NOT_DELETED",
                        CLINIC_A + "/logo/" + content + "|LOGO_NOT_DELETED");
    }

    /** Criterion of M05-T06: «una clínica no ve, sustituye ni quita el logo de otra». */
    @Test
    void aClinicNeitherSeesNorReplacesNorRemovesAnothersLogo() throws SQLException {
        assertThat(upload(ADMIN, CLINIC_A, PNG)).hasStatus(HttpStatus.OK);
        UUID logoOfA = rows(CLINIC_A).getFirst().id();

        // The administrator of B is not a member of A.
        assertForbidden(state(ADMIN_B, CLINIC_A));
        assertForbidden(upload(ADMIN_B, CLINIC_A, TestLogos.png(10, 10)));
        assertForbidden(remove(ADMIN_B, CLINIC_A));

        // In B, B's own logo: none, and A's is untouched by B's upload and removal.
        assertThat(state(ADMIN_B, CLINIC_B))
                .bodyJson()
                .extractingPath("$.attempt")
                .isNull();
        assertThat(upload(ADMIN_B, CLINIC_B, TestLogos.png(10, 10))).hasStatus(HttpStatus.OK);
        assertThat(remove(ADMIN_B, CLINIC_B)).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(rows(CLINIC_A)).extracting(LogoRow::id).containsExactly(logoOfA);
        assertThat(rows(CLINIC_B)).isEmpty();
        assertThat(storage.objects().keySet())
                .singleElement()
                .extracting(StorageKey::clinicId)
                .isEqualTo(CLINIC_A);
    }

    private MvcTestResult upload(UUID user, UUID clinic, byte[] content) {
        return mvc.put()
                .uri(LOGO)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(content)
                .exchange();
    }

    private MvcTestResult remove(UUID user, UUID clinic) {
        return mvc.delete()
                .uri(LOGO)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .exchange();
    }

    private MvcTestResult state(UUID user, UUID clinic) {
        return mvc.get()
                .uri(LOGO)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .exchange();
    }

    private void assertNothingKept() throws SQLException {
        assertThat(storage.objects()).isEmpty();
        assertThat(rows(CLINIC_A)).isEmpty();
        assertThat(orphans()).isEmpty();
    }

    record LogoRow(UUID id, UUID contentId, String mediaType, long sizeBytes, String sha256, int width, int height) {}

    private static List<LogoRow> rows(UUID clinic) throws SQLException {
        List<LogoRow> rows = new ArrayList<>();
        try (Connection connection = inClinic(clinic);
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT id, content_id, media_type, size_bytes, sha256, width, height FROM clinic_logo"
                                + " ORDER BY created_at DESC");
                ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                rows.add(new LogoRow(
                        result.getObject(1, UUID.class),
                        result.getObject(2, UUID.class),
                        result.getString(3),
                        result.getLong(4),
                        result.getString(5),
                        result.getInt(6),
                        result.getInt(7)));
            }
        }
        return rows;
    }

    private static List<String> orphans() throws SQLException {
        List<String> orphans = new ArrayList<>();
        try (Connection connection = inClinic(CLINIC_A);
                PreparedStatement statement =
                        connection.prepareStatement("SELECT storage_key || '|' || reason FROM storage_orphan");
                ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                orphans.add(result.getString(1));
            }
        }
        return orphans;
    }

    private static void insertPendingRow() {
        try {
            insertRow("PENDING_SCAN");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A logo of clinic A in {@code status}, committed in a transaction of its own. */
    private static UUID insertRow(String status) throws SQLException {
        UUID id = UUID.randomUUID();
        boolean pending = status.equals("PENDING_SCAN");
        boolean clean = status.equals("CLEAN");
        try (Connection connection = inClinic(CLINIC_A);
                PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO clinic_logo (id, tenant_id, content_id, media_type, size_bytes, sha256, width,"
                                + " height, status, next_scan_at, scanned_at, clean_size_bytes, clean_sha256,"
                                + " created_at, updated_at) VALUES (?, ?, gen_random_uuid(), 'image/png', 1,"
                                + " repeat('0', 64), 10, 10, ?, " + (pending ? "now(), NULL" : "NULL, now()") + ", "
                                + (clean ? "1, repeat('1', 64)" : "NULL, NULL") + ", now() - interval '1 minute',"
                                + " now())")) {
            statement.setObject(1, id);
            statement.setObject(2, CLINIC_A);
            statement.setString(3, status);
            statement.executeUpdate();
            connection.commit();
        }
        return id;
    }

    /** A transaction of the application in {@code clinic}, as the application opens one. */
    private static Connection inClinic(UUID clinic) throws SQLException {
        Connection connection = connectAsApplication();
        connection.setAutoCommit(false);
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
            statement.setString(1, clinic.toString());
            statement.execute();
        }
        return connection;
    }
}
