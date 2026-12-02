package es.crisbr.dentasoft;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * The test environment (M03-T02) runs with the profiles {@code prod,staging}: production's configuration plus what
 * {@code application-staging.yml} changes. Whatever that file changes, the API documentation stays off and
 * invitations keep asking for the OTP.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"prod", "staging"})
@WithTestEnvironment
class StagingProfileTests {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private Environment environment;

    @Test
    void hidesOpenApiDocumentAndSwaggerUi() {
        for (String path : List.of("/v3/api-docs", "/v3/api-docs/swagger-config", "/swagger-ui/index.html")) {
            assertThat(mvc.get().uri(path)).hasStatus(HttpStatus.UNAUTHORIZED);
            assertThat(mvc.get().uri(path).header(HttpHeaders.AUTHORIZATION, TestTokens.anyUser()))
                    .hasStatus(HttpStatus.NOT_FOUND)
                    .bodyText()
                    .doesNotContain("\"openapi\"", "<html");
        }
    }

    @Test
    void invitationsAskToConfigureTheOtp() {
        assertThat(environment.getProperty("dentasoft.keycloak-admin.invitation-configure-otp", Boolean.class))
                .isTrue();
    }

    @Test
    void healthDetailsStayHidden() {
        assertThat(environment.getProperty("management.endpoint.health.show-details"))
                .isEqualTo("never");
    }
}
