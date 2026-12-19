package app.dentasoft.tenancy.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** The platform's minimum retention period (M04-T05, ADR 0029): 5 years unless raised, never below the law's 5. */
class RetentionPropertiesTests {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(PropertiesConfiguration.class);

    @Test
    void defaultsToFifteenYears() {
        runner.run(
                context -> assertThat(context.getBean(RetentionProperties.class).minimumYears())
                        .isEqualTo(15));
    }

    @Test
    void acceptsARaisedMinimum() {
        runner.withPropertyValues("dentasoft.patients.retention.minimum-years=20")
                .run(context -> assertThat(
                                context.getBean(RetentionProperties.class).minimumYears())
                        .isEqualTo(20));
    }

    @ParameterizedTest
    @ValueSource(ints = {14, 5, 4, 0, -1, 101})
    void failsToStartBelowFifteenOrAboveAHundredYears(int years) {
        runner.withPropertyValues("dentasoft.patients.retention.minimum-years=" + years)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("minimumYears");
                });
    }

    @Test
    void theClinicsOwnPeriodAppliesUnlessItIsBelowTheMinimum() {
        RetentionProperties properties = new RetentionProperties(16);

        assertThat(properties.effectiveYears(null)).isEqualTo(16);
        assertThat(properties.effectiveYears(20)).isEqualTo(20);
        assertThat(properties.effectiveYears(15)).isEqualTo(16);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RetentionProperties.class)
    static class PropertiesConfiguration {}
}
