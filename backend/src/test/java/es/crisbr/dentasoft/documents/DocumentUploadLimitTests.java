package es.crisbr.dentasoft.documents;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.TestTokens;
import es.crisbr.dentasoft.identity.ClinicRole;
import es.crisbr.dentasoft.identity.IdentityTestDatabase;
import es.crisbr.dentasoft.shared.ApiSecurity;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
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

/** Each user uploads at most {@code dentasoft.documents.uploads-per-minute} documents a minute (M05-T02). */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryDocumentStorage.Configuration.class)
@TestPropertySource(properties = "dentasoft.documents.uploads-per-minute=2")
class DocumentUploadLimitTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d1a1");
    private static final UUID OTHER_RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d1a2");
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
    void pastTheLimitAnUploadIsA429AndNothingIsStored() {
        String patient = newPatient();
        assertThat(upload(RECEPTIONIST, patient)).hasStatus(HttpStatus.CREATED);
        assertThat(upload(RECEPTIONIST, patient)).hasStatus(HttpStatus.CREATED);

        MvcTestResult third = upload(RECEPTIONIST, patient);

        assertThat(third).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(third.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).matches("[1-9][0-9]*");
        assertThat(storage.objects()).hasSize(2);
        // The limit is each user's.
        assertThat(upload(OTHER_RECEPTIONIST, patient)).hasStatus(HttpStatus.CREATED);
    }

    private MvcTestResult upload(UUID user, String patient) {
        return mvc.post()
                .uri("/api/v1/clinic/patients/" + patient + "/documents?category=CONSENT")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .header("X-File-Name", "consentimiento.pdf")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(DocumentUploadApiTests.PDF)
                .exchange();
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
