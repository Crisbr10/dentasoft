package app.dentasoft.documents.internal;

import static app.dentasoft.TestPostgresConfiguration.connectAsApplication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestClamavContainer;
import app.dentasoft.TestData;
import app.dentasoft.TestEicar;
import app.dentasoft.TestTokens;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.documents.DocumentMediaType;
import app.dentasoft.documents.InMemoryDocumentStorage;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.TestLogos;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.io.UnsupportedEncodingException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The checks of an uploaded logo by a real {@code clamd} (M05-T06, ADR 0036): ClamAV scans the file as uploaded, only
 * then is it decoded and encoded again, and only a clean copy replaces the logo in use.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryLogoObjects.Configuration.class)
@ExtendWith(OutputCaptureExtension.class)
class LogoScanTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000106a");

    @DynamicPropertySource
    static void clamd(DynamicPropertyRegistry registry) {
        registry.add("dentasoft.clamav.host", TestClamavContainer::host);
        registry.add("dentasoft.clamav.port", TestClamavContainer::port);
    }

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private InMemoryDocumentStorage storage;

    @Autowired
    private InMemoryLogoObjects deletions;

    @Autowired
    private LogoScans scans;

    record Row(
            UUID id,
            UUID contentId,
            String status,
            @Nullable String signature,
            @Nullable Long cleanSize) {}

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinic(TestData.CLINIC_A, "ACTIVE");
        IdentityTestDatabase.insertUser(ADMIN);
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        storage.clear();
        deletions.clear();
    }

    @AfterEach
    void deleteData() throws SQLException {
        storage.clear();
        deletions.clear();
        TenancyTestDatabase.deleteClinicsAnd(List.of("storage_orphan", "clinic_logo", "clinic_membership"));
        IdentityTestDatabase.deleteUsers(List.of(ADMIN));
    }

    @Test
    void aCleanLogoIsEncodedAgainAndBecomesTheOneInUse(CapturedOutput output) throws SQLException {
        byte[] original = TestLogos.withHiddenContent(TestLogos.png(40, 20));
        upload(original);

        Row row = awaitFinal();

        assertThat(row.status()).isEqualTo("CLEAN");
        // Only the clean copy is left: a PNG of the same size, without what was hidden in the file.
        // Deleted once the result is committed, on the listener's thread.
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(keys()).containsExactly(CLINIC_A + "/logo/" + row.contentId()));
        byte[] copy = storage.objects().values().iterator().next().content();
        assertThat(storage.objects().values().iterator().next().contentType()).isEqualTo("image/png");
        assertThat(TestLogos.holdsHiddenContent(copy)).isFalse();
        assertThat(LogoImages.inspect(copy, 2000, 2000))
                .isEqualTo(new LogoImages.Inspected(DocumentMediaType.PNG, 40, 20));
        assertThat(row.cleanSize()).isEqualTo(copy.length);

        MvcTestResult state = state();
        assertThat(state)
                .bodyJson()
                .extractingPath("$.active.id")
                .isEqualTo(row.id().toString());
        assertThat(state).bodyJson().extractingPath("$.attempt").isNull();
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() ->
                        assertThat(AuditLogDatabase.actions(CLINIC_A, row.id())).containsExactly("CREATE", "UPDATE"));
        assertThat(output).contains("Logo " + row.id() + " is clean and in use");
    }

    /** Criterion of M05-T06: «uno infectado no se sirve». */
    @Test
    void anInfectedLogoIsNeverDecodedNorServed() throws SQLException {
        upload(TestEicar.appendedTo(TestLogos.png(10, 10)));

        Row row = awaitFinal();

        assertThat(row.status()).isEqualTo("INFECTED");
        assertThat(row.signature()).containsIgnoringCase("Eicar");
        assertThat(row.cleanSize()).isNull();
        // Deleted once the result is committed, on the listener's thread.
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(storage.objects()).isEmpty());
        assertThat(state()).bodyJson().extractingPath("$.active").isNull();
        assertThat(state()).bodyJson().extractingPath("$.attempt").isEqualTo("INFECTED");
    }

    /** Clean for ClamAV, but not decodable by the JDK: refused with a status the screen explains. */
    @Test
    void anImageThatCannotBeDecodedIsInvalid() throws SQLException {
        upload(TestLogos.arithmeticJpeg());

        Row row = awaitFinal();

        assertThat(row.status()).isEqualTo("INVALID_IMAGE");
        // Deleted once the result is committed, on the listener's thread.
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(storage.objects()).isEmpty());
        assertThat(state()).bodyJson().extractingPath("$.attempt").isEqualTo("INVALID_IMAGE");
    }

    @Test
    void theLogoInUseStaysUntilTheNewOneIsCleanAndIsThenDeleted() throws SQLException {
        upload(TestLogos.png(30, 30));
        Row first = awaitFinal();

        upload(TestLogos.jpeg(60, 40));

        await().atMost(Duration.ofSeconds(30))
                .until(() -> rows().size() == 1
                        && !rows().getFirst().id().equals(first.id())
                        && rows().getFirst().status().equals("CLEAN"));
        Row second = rows().getFirst();
        // Deleted once the result is committed, on the listener's thread.
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(keys()).containsExactly(CLINIC_A + "/logo/" + second.contentId()));
        assertThat(state())
                .bodyJson()
                .extractingPath("$.active.id")
                .isEqualTo(second.id().toString());
        assertThat(state()).bodyJson().extractingPath("$.active.width").isEqualTo(60);
        assertThat(AuditLogDatabase.actions(CLINIC_A, first.id())).containsExactly("CREATE", "UPDATE", "DELETE");
    }

    @Test
    void anInfectedReplacementLeavesTheLogoInUse() throws SQLException {
        upload(TestLogos.png(30, 30));
        Row first = awaitFinal();

        upload(TestEicar.appendedTo(TestLogos.png(12, 12)));
        await().atMost(Duration.ofSeconds(30))
                .until(() -> rows().stream().anyMatch(row -> row.status().equals("INFECTED")));

        assertThat(rows()).extracting(Row::id).contains(first.id());
        // Deleted once the result is committed, on the listener's thread.
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(keys()).containsExactly(CLINIC_A + "/logo/" + first.contentId()));
        assertThat(state())
                .bodyJson()
                .extractingPath("$.active.id")
                .isEqualTo(first.id().toString());
        assertThat(state()).bodyJson().extractingPath("$.attempt").isEqualTo("INFECTED");
    }

    /** Removed while it was checked: whatever its check stored is deleted. */
    @Test
    void aLogoRemovedWhileCheckedLeavesNothingStored() throws SQLException {
        UUID logo = insertPending();
        UUID content = rows().getFirst().contentId();
        TenancyTestDatabase.class.getName();
        storage.store(
                asClinic(() -> StorageKey.forLogoUpload(content)),
                new java.io.ByteArrayInputStream(TestLogos.png(8, 8)),
                TestLogos.png(8, 8).length,
                "image/png");
        assertThat(mvc.delete()
                        .uri("/api/v1/clinic/logo")
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                TestTokens.token(ADMIN).bearer())
                        .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                        .exchange())
                .hasStatus(HttpStatus.NO_CONTENT);

        scans.check(CLINIC_A, logo);

        assertThat(rows()).isEmpty();
        assertThat(storage.objects()).isEmpty();
    }

    /** A failure nobody expected still counts as a try: the logo waits longer each time instead of for ever. */
    @Test
    void aCheckThatFailsUnexpectedlyIsTriedAgainLater() throws SQLException {
        UUID logo = insertPending();
        UUID content = rows().getFirst().contentId();
        byte[] png = TestLogos.png(8, 8);
        asClinic(() -> storage.store(
                StorageKey.forLogoUpload(content), new java.io.ByteArrayInputStream(png), png.length, "image/png"));
        storage.afterStore(key -> {
            throw new IllegalStateException("Unexpected");
        });

        scans.check(CLINIC_A, logo);

        try (Connection connection = inClinicA();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT status, scan_attempts, next_scan_at > now() FROM clinic_logo WHERE id = ?")) {
            statement.setObject(1, logo);
            try (ResultSet row = statement.executeQuery()) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString(1)).isEqualTo("PENDING_SCAN");
                assertThat(row.getInt(2)).isOne();
                assertThat(row.getBoolean(3)).isTrue();
            }
        }
    }

    @Test
    void aFinalCheckIsLeftAsItIs() throws SQLException {
        upload(TestLogos.png(10, 10));
        Row checked = awaitFinal();

        scans.check(CLINIC_A, checked.id());
        scans.retryDue();

        assertThat(rows()).containsExactly(checked);
    }

    private void upload(byte[] content) {
        assertThat(mvc.put()
                        .uri("/api/v1/clinic/logo")
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                TestTokens.token(ADMIN).bearer())
                        .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(content)
                        .exchange())
                .hasStatus(HttpStatus.OK);
    }

    private MvcTestResult state() {
        return mvc.get()
                .uri("/api/v1/clinic/logo")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(ADMIN).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange();
    }

    private List<String> keys() {
        return storage.objects().keySet().stream().map(StorageKey::value).toList();
    }

    private static <T> T asClinic(java.util.function.Supplier<T> action) {
        return app.dentasoft.tenancy.TenantContext.callAs(CLINIC_A, action::get);
    }

    private static Row awaitFinal() {
        return await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> rows().isEmpty() ? null : rows().getFirst(),
                        row -> row != null && !row.status().equals("PENDING_SCAN"));
    }

    private static List<Row> rows() throws SQLException {
        List<Row> rows = new ArrayList<>();
        try (Connection connection = inClinicA();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT id, content_id, status, scan_signature, clean_size_bytes FROM clinic_logo"
                                + " ORDER BY created_at DESC");
                ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                rows.add(new Row(
                        result.getObject(1, UUID.class),
                        result.getObject(2, UUID.class),
                        result.getString(3),
                        result.getString(4),
                        result.getObject(5, Long.class)));
            }
        }
        return rows;
    }

    private static UUID insertPending() throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = inClinicA();
                PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO clinic_logo (id, tenant_id, content_id, media_type, size_bytes, sha256, width,"
                                + " height, status, next_scan_at, created_at, updated_at) VALUES (?, ?,"
                                + " gen_random_uuid(), 'image/png', 1, repeat('0', 64), 8, 8, 'PENDING_SCAN', now(),"
                                + " now(), now())")) {
            statement.setObject(1, id);
            statement.setObject(2, CLINIC_A);
            statement.executeUpdate();
            connection.commit();
        }
        return id;
    }

    private static Connection inClinicA() throws SQLException {
        Connection connection = connectAsApplication();
        connection.setAutoCommit(false);
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
            statement.setString(1, CLINIC_A.toString());
            statement.execute();
        }
        return connection;
    }

    @SuppressWarnings("unused")
    private static String body(MvcTestResult result) throws UnsupportedEncodingException {
        return result.getResponse().getContentAsString();
    }
}
