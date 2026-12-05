package es.crisbr.dentasoft.shared;

import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.WithTestEnvironment;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.validation.FieldError;

class DentasoftUrlsTests {

    /** With the encryption keys, which the same configuration binds: only the URLs are missing or wrong here. */
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SharedConfiguration.class)
            .withPropertyValues(
                    "dentasoft.crypto.field-keys=" + WithTestEnvironment.CRYPTO_FIELD_KEYS,
                    "dentasoft.crypto.active-field-key=" + WithTestEnvironment.CRYPTO_ACTIVE_FIELD_KEY,
                    "dentasoft.crypto.blind-index-key=" + WithTestEnvironment.CRYPTO_BLIND_INDEX_KEY);

    @Test
    void bindsTheThreeUrls() {
        runner.withPropertyValues(
                        "dentasoft.urls.app=https://app.dentasoft.test",
                        "dentasoft.urls.api=https://api.dentasoft.test",
                        "dentasoft.urls.auth=https://auth.dentasoft.test")
                .run(context -> assertThat(context.getBean(DentasoftUrls.class))
                        .isEqualTo(new DentasoftUrls(
                                "https://app.dentasoft.test",
                                "https://api.dentasoft.test",
                                "https://auth.dentasoft.test")));
    }

    @Test
    void failsToStartWithoutUrlsAndNamesEveryMissingVariable() {
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .hasMessageContaining("DENTASOFT_URLS_APP")
                    .hasMessageContaining("DENTASOFT_URLS_API")
                    .hasMessageContaining("DENTASOFT_URLS_AUTH");
        });
    }

    @Test
    void failureNamesOnlyTheMissingVariable() {
        runner.withPropertyValues(
                        "dentasoft.urls.app=https://app.dentasoft.test",
                        "dentasoft.urls.auth=https://auth.dentasoft.test")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .rootCause()
                            .hasMessageContaining("DENTASOFT_URLS_API")
                            .message()
                            .doesNotContain("DENTASOFT_URLS_APP")
                            .doesNotContain("DENTASOFT_URLS_AUTH");
                });
    }

    @Test
    void rejectsAnInvalidUrl() {
        runner.withPropertyValues(
                        "dentasoft.urls.app=not a url",
                        "dentasoft.urls.api=https://api.dentasoft.test",
                        "dentasoft.urls.auth=https://auth.dentasoft.test")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .rootCause()
                            .isInstanceOfSatisfying(
                                    BindValidationException.class,
                                    ex -> assertThat(ex.getValidationErrors().getAllErrors())
                                            .singleElement()
                                            .isInstanceOfSatisfying(FieldError.class, error -> {
                                                assertThat(error.getObjectName())
                                                        .isEqualTo("dentasoft.urls");
                                                assertThat(error.getField()).isEqualTo("app");
                                                assertThat(error.getCode()).isEqualTo("URL");
                                            }));
                });
    }
}
