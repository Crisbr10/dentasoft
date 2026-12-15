package app.dentasoft.documents;

import static app.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestTokens;
import app.dentasoft.WithJwtUser;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.documents.internal.InMemoryLogoObjects;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import app.dentasoft.tenancy.TenantContext;
import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The logo in use as every member of the clinic sees it (M05-T06, ADR 0036): a signed URL to its clean copy, never
 * audited but limited per user ({@link ClinicLogoDownloadLimitTests}), and its bytes for the PDF only while it is
 * clean. Every image is invented.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryLogoObjects.Configuration.class)
@TestPropertySource(properties = "dentasoft.documents.download-urls-per-minute=1000")
class ClinicLogoDownloadTests {

    private static final String URL = "/api/v1/clinic/logo/download-url";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000107a");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000107b");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000107c");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000107d");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000107e");
    private static final UUID ADMIN_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000107f");
    private static final List<UUID> USERS = List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, ADMIN_B);

    private static final byte[] CLEAN_COPY = TestLogos.transparentPng();

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private InMemoryDocumentStorage storage;

    @Autowired
    private ClinicLogos logos;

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
    }

    @AfterEach
    void deleteData() throws SQLException {
        storage.clear();
        TenancyTestDatabase.deleteClinicsAnd(List.of("storage_orphan", "clinic_logo", "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA", "RECEPCION", "ODONTOLOGO", "HIGIENISTA", "FACTURACION"})
    void everyMemberGetsASignedUrlToTheCleanCopyAsPng(String role) throws SQLException {
        UUID user = switch (role) {
            case "ADMIN_CLINICA" -> ADMIN;
            case "RECEPCION" -> RECEPTIONIST;
            case "ODONTOLOGO" -> DENTIST;
            case "HIGIENISTA" -> HYGIENIST;
            default -> BILLING;
        };
        Inserted logo = insertClean(CLINIC_A);

        MvcTestResult result = issue(user, CLINIC_A);

        assertThat(result).hasStatusOk();
        assertThat(result)
                .bodyJson()
                .extractingPath("$.url")
                .isEqualTo("https://s3.dentasoft.test/" + CLINIC_A + "/logo/" + logo.contentId());
        assertThat(result).bodyJson().extractingPath("$.expiresAt").isNotNull();
        assertThat(storage.signed())
                .containsExactly(new InMemoryDocumentStorage.Signed(
                        TenantContext.callAs(CLINIC_A, () -> StorageKey.forLogo(logo.contentId())),
                        "logo.png",
                        "image/png",
                        DownloadDisposition.INLINE,
                        DownloadUrlLifetime.DEFAULT));
    }

    /** The logo is not personal data, and its URL is asked for on many screens. */
    @Test
    void theUrlIsNotAudited() throws SQLException {
        Inserted logo = insertClean(CLINIC_A);

        assertThat(issue(DENTIST, CLINIC_A)).hasStatusOk();

        assertThat(AuditLogDatabase.entries(CLINIC_A, logo.id())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"NONE", "PENDING_SCAN", "INFECTED", "SCAN_FAILED", "INVALID_IMAGE"})
    void withoutACleanLogoThereIsNoUrl(String status) throws SQLException {
        if (!status.equals("NONE")) {
            insert(CLINIC_A, status, null);
        }

        MvcTestResult result = issue(DENTIST, CLINIC_A);

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("La clínica no tiene ningún logo en uso.");
        assertThat(storage.signed()).isEmpty();
    }

    /** Criterion of M05-T06: «una clínica no ve […] el logo de otra». */
    @Test
    void aClinicNeverGetsTheLogoOfAnother() throws SQLException {
        insertClean(CLINIC_A);

        assertThat(issue(ADMIN_B, CLINIC_B)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(issue(ADMIN_B, CLINIC_A)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(storage.signed()).isEmpty();
    }

    @Test
    void anAnonymousRequestIsUnauthorized() {
        assertThat(mvc.post()
                        .uri(URL)
                        .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                        .exchange())
                .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    /** For the PDF (criterion of M05-T06): the bytes of the clean copy, only while it is the logo in use. */
    @Test
    @WithJwtUser(sub = "5f0c2b1e-0000-4000-8000-00000000107c", roles = "ODONTOLOGO")
    void thePdfGetsTheCleanCopy() throws SQLException {
        insertClean(CLINIC_A);

        assertThat(cleanLogo(CLINIC_A))
                .hasValueSatisfying(bytes -> assertThat(bytes).isEqualTo(CLEAN_COPY));
        assertThat(cleanLogo(CLINIC_B)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"NONE", "PENDING_SCAN", "INFECTED", "SCAN_FAILED", "INVALID_IMAGE"})
    @WithJwtUser(sub = "5f0c2b1e-0000-4000-8000-00000000107c", roles = "ODONTOLOGO")
    void withoutACleanLogoThePdfGoesWithoutIt(String status) throws SQLException {
        if (!status.equals("NONE")) {
            Inserted logo = insert(CLINIC_A, status, null);
            // Even if something were stored where its clean copy would be.
            store(CLINIC_A, logo.contentId(), CLEAN_COPY);
        }

        assertThat(cleanLogo(CLINIC_A)).isEmpty();
    }

    /** Only the bytes the checks stored: anything else in that place, or nothing, leaves the PDF without logo. */
    @Test
    @WithJwtUser(sub = "5f0c2b1e-0000-4000-8000-00000000107c", roles = "ODONTOLOGO")
    void aCleanCopyThatIsNotTheStoredOneIsNotUsed() throws SQLException {
        Inserted logo = insert(CLINIC_A, "CLEAN", CLEAN_COPY);
        store(CLINIC_A, logo.contentId(), TestLogos.png(5, 5));
        assertThat(cleanLogo(CLINIC_A)).isEmpty();

        storage.clear();
        assertThat(cleanLogo(CLINIC_A)).isEmpty();
    }

    /** The clean copy is a PNG that may be larger than any upload: it is read whole, by its recorded size. */
    @Test
    @WithJwtUser(sub = "5f0c2b1e-0000-4000-8000-00000000107c", roles = "ODONTOLOGO")
    void aCleanCopyLargerThanAnyUploadIsReadWhole() throws SQLException {
        byte[] large = new byte[11 * 1024 * 1024];
        java.util.Arrays.fill(large, (byte) 7);
        Inserted logo = insert(CLINIC_A, "CLEAN", large);
        store(CLINIC_A, logo.contentId(), large);

        assertThat(cleanLogo(CLINIC_A))
                .hasValueSatisfying(bytes -> assertThat(bytes).isEqualTo(large));
    }

    private Optional<byte[]> cleanLogo(UUID clinic) {
        return TenantContext.callAs(clinic, () -> logos.cleanLogo());
    }

    private MvcTestResult issue(UUID user, UUID clinic) {
        return mvc.post()
                .uri(URL)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .exchange();
    }

    record Inserted(UUID id, UUID contentId) {}

    /** A clean logo of {@code clinic} whose clean copy is {@link #CLEAN_COPY}, stored. */
    private Inserted insertClean(UUID clinic) throws SQLException {
        Inserted logo = insert(clinic, "CLEAN", CLEAN_COPY);
        store(clinic, logo.contentId(), CLEAN_COPY);
        return logo;
    }

    private void store(UUID clinic, UUID contentId, byte[] content) {
        TenantContext.runAs(
                clinic,
                () -> storage.store(
                        StorageKey.forLogo(contentId), new ByteArrayInputStream(content), content.length, "image/png"));
    }

    /** A logo of {@code clinic} in {@code status}; a clean one records {@code cleanCopy} as its clean copy. */
    private static Inserted insert(UUID clinic, String status, byte @Nullable [] cleanCopy) throws SQLException {
        UUID id = UUID.randomUUID();
        UUID content = UUID.randomUUID();
        boolean pending = status.equals("PENDING_SCAN");
        try (Connection connection = connectAsApplication()) {
            connection.setAutoCommit(false);
            try (PreparedStatement tenant =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                tenant.setString(1, clinic.toString());
                tenant.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO clinic_logo (id, tenant_id, content_id, media_type, size_bytes, sha256, width,"
                            + " height, status, next_scan_at, scanned_at, clean_size_bytes, clean_sha256,"
                            + " created_at, updated_at) VALUES (?, ?, ?, 'image/png', 1, repeat('0', 64), 10, 10, ?, "
                            + (pending ? "now(), NULL" : "NULL, now()") + ", ?, ?, now(), now())")) {
                statement.setObject(1, id);
                statement.setObject(2, clinic);
                statement.setObject(3, content);
                statement.setString(4, status);
                statement.setObject(5, cleanCopy == null ? null : (long) cleanCopy.length);
                statement.setString(6, cleanCopy == null ? null : sha256(cleanCopy));
                statement.executeUpdate();
            }
            connection.commit();
        }
        return new Inserted(id, content);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
