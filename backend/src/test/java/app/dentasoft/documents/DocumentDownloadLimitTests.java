package app.dentasoft.documents;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestTokens;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Each user gets at most {@code dentasoft.documents.download-urls-per-minute} download URLs a minute (M05-T03). */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryDocumentStorage.Configuration.class)
@TestPropertySource(properties = "dentasoft.documents.download-urls-per-minute=2")
class DocumentDownloadLimitTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d8a1");
    private static final UUID OTHER_RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d8a2");
    private static final List<UUID> USERS = List.of(RECEPTIONIST, OTHER_RECEPTIONIST);

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private InMemoryDocumentStorage storage;

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinic(TestData.CLINIC_A, "ACTIVE");
        for (UUID user : USERS) {
            IdentityTestDatabase.insertUser(user);
            IdentityTestDatabase.insertMembership(CLINIC_A, user, ClinicRole.RECEPCION, true);
        }
        storage.clear();
    }

    @AfterEach
    void deleteData() throws SQLException {
        storage.clear();
        TenancyTestDatabase.deleteClinicsAnd(
                List.of("document", "patient_contact", "patient", "patient_record_counter", "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @Test
    void pastTheLimitAUrlIsA429AndNothingIsSigned() throws Exception {
        String patient = newPatient();
        UUID consent = DocumentDownloadApiTests.clean(upload(patient));
        assertThat(issue(RECEPTIONIST, patient, consent)).hasStatus(HttpStatus.OK);
        assertThat(issue(RECEPTIONIST, patient, consent)).hasStatus(HttpStatus.OK);

        MvcTestResult third = issue(RECEPTIONIST, patient, consent);

        assertThat(third).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(third.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).matches("[1-9][0-9]*");
        assertThat(third.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain("url");
        assertThat(storage.signed()).hasSize(2);
        // The limit is each user's.
        assertThat(issue(OTHER_RECEPTIONIST, patient, consent)).hasStatus(HttpStatus.OK);
    }

    private MvcTestResult issue(UUID user, String patient, UUID document) {
        return mvc.post()
                .uri("/api/v1/clinic/patients/" + patient + "/documents/" + document + "/download-url")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange();
    }

    private UUID upload(String patient) {
        MvcTestResult result = mvc.post()
                .uri("/api/v1/clinic/patients/" + patient + "/documents?category=CONSENT")
                .header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.token(RECEPTIONIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .header("X-File-Name", "consentimiento.pdf")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(DocumentUploadApiTests.PDF)
                .exchange();
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return UUID.fromString(JsonPath.read(
                new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8), "$.id"));
    }

    private String newPatient() {
        MvcTestResult created = mvc.post()
                .uri("/api/v1/clinic/patients")
                .header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.token(RECEPTIONIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"givenName\":\"Ana\",\"familyName\":\"Prueba\"}")
                .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(new String(created.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8), "$.id");
    }
}
