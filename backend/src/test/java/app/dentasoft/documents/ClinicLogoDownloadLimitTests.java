package app.dentasoft.documents;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestTokens;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The URLs of the logo are not audited, but limited per user like those of documents (M05-T06): {@code
 * dentasoft.documents.download-urls-per-minute}. A request without logo counts too.
 */
@IntegrationTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "dentasoft.documents.download-urls-per-minute=2")
class ClinicLogoDownloadLimitTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID USER = UUID.fromString("5f0c2b1e-0000-4000-8000-000000001080");

    @Autowired
    private MockMvcTester mvc;

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinic(TestData.CLINIC_A, "ACTIVE");
        IdentityTestDatabase.insertUser(USER);
        IdentityTestDatabase.insertMembership(CLINIC_A, USER, ClinicRole.RECEPCION, true);
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("clinic_logo", "clinic_membership"));
        IdentityTestDatabase.deleteUsers(List.of(USER));
    }

    @Test
    void theUrlsOfAUserAreLimited() {
        assertThat(issue()).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(issue()).hasStatus(HttpStatus.NOT_FOUND);

        MvcTestResult limited = issue();

        assertThat(limited).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(limited).headers().containsHeader(HttpHeaders.RETRY_AFTER);
    }

    private MvcTestResult issue() {
        return mvc.post()
                .uri("/api/v1/clinic/logo/download-url")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(USER).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange();
    }
}
