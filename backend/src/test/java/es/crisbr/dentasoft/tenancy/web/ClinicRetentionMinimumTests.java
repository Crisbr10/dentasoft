package es.crisbr.dentasoft.tenancy.web;

import static es.crisbr.dentasoft.tenancy.web.ClinicConfigurationControllerTests.send;
import static es.crisbr.dentasoft.tenancy.web.ClinicConfigurationControllerTests.settings;
import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.tenancy.internal.ClinicConfigurationTestBase;
import es.crisbr.dentasoft.tenancy.persistence.ClinicSettings;
import es.crisbr.dentasoft.tenancy.persistence.ClinicSettingsRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A platform that raises the minimum retention period above the legal 5 years (M04-T05, ADR 0029): the clinic cannot
 * set less, and a clinic with none of its own gets the raised minimum.
 */
@AutoConfigureMockMvc(addFilters = false)
@TestPropertySource(properties = "dentasoft.patients.retention.minimum-years=6")
class ClinicRetentionMinimumTests extends ClinicConfigurationTestBase {

    private static final String SETTINGS = "/api/v1/clinic/settings";

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private ClinicSettingsRepository settingsRepository;

    @Autowired
    private TransactionTemplate transaction;

    @Test
    void readsTheRaisedMinimum() {
        MvcTestResult result = asClinicA(() -> mvc.get().uri(SETTINGS).exchange());

        assertThat(result)
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.minimumRetentionYears")
                .isEqualTo(6);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.effectiveRetentionYears")
                .isEqualTo(6);
    }

    @Test
    void rejectsAPeriodBelowTheRaisedMinimumAndAcceptsTheMinimum() {
        assertThat(asClinicA(() -> send(mvc.put().uri(SETTINGS), settings(5, 0))))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .satisfies(body -> {
                    assertThat(body).extractingPath("$.title").isEqualTo("Plazo de conservación no válido");
                    assertThat(body)
                            .extractingPath("$.detail")
                            .isEqualTo("El plazo de conservación no puede ser inferior al mínimo de la plataforma:"
                                    + " 6 años.");
                });
        assertThat(asClinicA(() -> mvc.get().uri(SETTINGS).exchange()))
                .bodyJson()
                .extractingPath("$.version")
                .isEqualTo(0);

        assertThat(asClinicA(() -> send(mvc.put().uri(SETTINGS), settings(6, 0))))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.retentionYears")
                .isEqualTo(6);
    }

    /**
     * A clinic that set 5 years before the platform raised its minimum to 6 still saves its other settings: sending its
     * stored period back unchanged is accepted (the minimum applies anyway), and only a new value below it is refused.
     */
    @Test
    void aStoredPeriodBelowARaisedMinimumDoesNotBlockTheOtherSettings() {
        asClinicA(() -> transaction.execute(status -> {
            ClinicSettings stored = settingsRepository.findAll().getFirst();
            stored.setRetentionYears(5);
            return settingsRepository.save(stored);
        }));
        long version = asClinicA(() -> transaction.execute(
                status -> settingsRepository.findAll().getFirst().getVersion()));

        assertThat(asClinicA(() -> send(mvc.put().uri(SETTINGS), settings(5, version))))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.effectiveRetentionYears")
                .isEqualTo(6);
    }
}
