package es.crisbr.dentasoft.tenancy.internal;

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
    void defaultsToFiveYears() {
        runner.run(
                context -> assertThat(context.getBean(RetentionProperties.class).minimumYears())
                        .isEqualTo(5));
    }

    @Test
    void acceptsARaisedMinimum() {
        runner.withPropertyValues("dentasoft.patients.retention.minimum-years=15")
                .run(context -> assertThat(
                                context.getBean(RetentionProperties.class).minimumYears())
                        .isEqualTo(15));
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 0, -1, 101})
    void failsToStartBelowFiveOrAboveAHundredYears(int years) {
        runner.withPropertyValues("dentasoft.patients.retention.minimum-years=" + years)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("minimumYears");
                });
    }

    @Test
    void theClinicsOwnPeriodAppliesUnlessItIsBelowTheMinimum() {
        RetentionProperties properties = new RetentionProperties(6);

        assertThat(properties.effectiveYears(null)).isEqualTo(6);
        assertThat(properties.effectiveYears(15)).isEqualTo(15);
        assertThat(properties.effectiveYears(5)).isEqualTo(6);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RetentionProperties.class)
    static class PropertiesConfiguration {}
}
