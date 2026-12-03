package es.crisbr.dentasoft.identity.internal.keycloak;

import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.shared.DentasoftUrls;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.FileSystemResource;

/**
 * Invitations ask for the OTP everywhere except in the local profile (M02-T12), with the real {@code application*.yml}
 * files: {@code dentasoft.keycloak-admin.invitation-configure-otp} is {@code true} unless {@code application-local.yml}
 * turns it off, and the application refuses to start when it is off anywhere else.
 */
class InvitationOtpConfigurationTests {

    private static final String PROPERTY = "dentasoft.keycloak-admin.invitation-configure-otp";
    private static final List<String> WITH_OTP = List.of("VERIFY_EMAIL", "UPDATE_PASSWORD", "CONFIGURE_TOTP");
    private static final List<String> WITHOUT_OTP = List.of("VERIFY_EMAIL", "UPDATE_PASSWORD");

    /**
     * The application's own configuration files, plus what every environment but local sets from variables: the base
     * URL of Keycloak (from {@code dentasoft.urls.auth}) and the client secret.
     */
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(KeycloakAdminConfiguration.class)
            .withBean(
                    DentasoftUrls.class,
                    () -> new DentasoftUrls(
                            "https://app.dentasoft.test", "https://api.dentasoft.test", "https://auth.dentasoft.test"))
            .withPropertyValues(
                    "dentasoft.keycloak-admin.base-url=https://auth.dentasoft.test",
                    "dentasoft.keycloak-admin.client-secret=not-a-secret-only-for-this-test");

    @Test
    void withoutAProfileInvitationsAskToConfigureTheOtp() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(invitationActions(context.getBean(KeycloakAdmin.class))).isEqualTo(WITH_OTP);
        });
    }

    @Test
    void withTheProdProfileInvitationsAskToConfigureTheOtp() {
        runner.withPropertyValues("spring.profiles.active=prod").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(invitationActions(context.getBean(KeycloakAdmin.class))).isEqualTo(WITH_OTP);
        });
    }

    /** The test environment: production's profile plus {@code application-staging.yml} (M03-T02). */
    @Test
    void withTheProdAndStagingProfilesInvitationsAskToConfigureTheOtp() {
        runner.withPropertyValues("spring.profiles.active=prod,staging").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(invitationActions(context.getBean(KeycloakAdmin.class))).isEqualTo(WITH_OTP);
        });
    }

    @Test
    void theLocalProfileInvitationsDoNotAskForTheOtp() {
        runner.withPropertyValues("spring.profiles.active=local").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(invitationActions(context.getBean(KeycloakAdmin.class))).isEqualTo(WITHOUT_OTP);
        });
    }

    /**
     * Turned off by a variable or a file, the application starts only if {@code local} is its only profile: never with
     * no profile, another profile, or {@code local} next to any other (staging, prod, test…).
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "prod",
                "staging",
                "test",
                "local,prod",
                "prod,local",
                "local,staging",
                "staging,local",
                "local,test",
                "local,dev"
            })
    void turningTheOtpOffUnlessLocalIsTheOnlyProfileStopsTheApplication(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles, PROPERTY + "=false")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(PROPERTY)
                        .hasMessageContaining("local"));
    }

    /**
     * The same with an environment variable, as a deployment would set it. Spring Boot maps variable names only in
     * sources named {@code systemEnvironment} or ending in {@code -systemEnvironment}.
     */
    @Test
    void turningTheOtpOffWithAnEnvironmentVariableStopsTheApplication() {
        runner.withInitializer(context -> context.getEnvironment()
                        .getPropertySources()
                        .addFirst(new SystemEnvironmentPropertySource(
                                "test-systemEnvironment",
                                Map.of("DENTASOFT_KEYCLOAKADMIN_INVITATIONCONFIGUREOTP", "false"))))
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(PROPERTY));
    }

    /**
     * {@code application-local.yml} turns it off, so the local profile next to any other active one does not start
     * either. A profile added with {@code spring.profiles.include} is in {@link
     * #anIncludedProfileNextToLocalStopsTheApplication}.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "spring.profiles.active=local,prod",
                "spring.profiles.active=local,staging",
                "spring.profiles.active=staging,local",
                "spring.profiles.active=local,test"
            })
    void theLocalProfileNextToAnotherStopsTheApplication(String profiles) {
        runner.withPropertyValues(profiles)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(PROPERTY));
    }

    /** A profile added with {@code spring.profiles.include} counts as much as an active one. */
    @Test
    void anIncludedProfileNextToLocalStopsTheApplication() {
        runner.withPropertyValues("spring.profiles.active=local", "spring.profiles.include=staging")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(PROPERTY));
    }

    /** With no active profile, Spring uses the default ones: {@code local} alone as the default is the local profile. */
    @Test
    void localAsTheOnlyDefaultProfileTurnsTheOtpOff() {
        runner.withPropertyValues("spring.profiles.default=local").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(invitationActions(context.getBean(KeycloakAdmin.class))).isEqualTo(WITHOUT_OTP);
        });
    }

    /** Another default profile next to {@code local} counts like an active one. */
    @Test
    void localNextToAnotherDefaultProfileStopsTheApplication() {
        runner.withPropertyValues("spring.profiles.default=local,staging")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(PROPERTY));
    }

    /** Only {@code application-local.yml} sets the property to {@code false}, in any of its documents. */
    @Test
    void onlyTheLocalFileTurnsTheOtpOff() throws IOException {
        Path resources = Path.of("src", "main", "resources");
        try (Stream<Path> files = Files.list(resources)) {
            List<Path> configuration = files.filter(
                            file -> file.getFileName().toString().matches("application.*\\.ya?ml"))
                    .toList();
            assertThat(configuration)
                    .contains(resources.resolve("application.yml"), resources.resolve("application-local.yml"));
            for (Path file : configuration) {
                boolean local = file.getFileName().toString().startsWith("application-local.");
                for (PropertySource<?> document :
                        new YamlPropertySourceLoader().load(file.toString(), new FileSystemResource(file))) {
                    Object value = document.getProperty(PROPERTY);
                    if (local) {
                        assertThat(value).as(file + " turns it off").isEqualTo(false);
                    } else {
                        assertThat(value).as(file.toString()).isIn(null, true);
                    }
                }
            }
        }
    }

    private static List<String> invitationActions(KeycloakAdmin admin) {
        return ((RestKeycloakAdmin) admin).invitationActions();
    }
}
