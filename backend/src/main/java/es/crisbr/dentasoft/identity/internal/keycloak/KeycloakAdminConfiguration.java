package es.crisbr.dentasoft.identity.internal.keycloak;

import es.crisbr.dentasoft.shared.DentasoftUrls;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * The {@link KeycloakAdmin} of the application. Building it asks Keycloak for nothing: the first token is requested on
 * the first call, so the application starts while Keycloak is down.
 *
 * <p>It refuses to start if invitations would not ask for the OTP ({@code
 * dentasoft.keycloak-admin.invitation-configure-otp=false}) outside the {@code local} profile, or with {@code local}
 * and {@code prod} together: however the property got there, a file or an environment variable (M02-T12).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KeycloakAdminProperties.class)
class KeycloakAdminConfiguration {

    KeycloakAdminConfiguration(KeycloakAdminProperties properties, Environment environment) {
        if (!properties.invitationConfigureOtp()
                && (!environment.matchesProfiles("local") || environment.matchesProfiles("prod"))) {
            throw new IllegalStateException("dentasoft.keycloak-admin.invitation-configure-otp=false is only allowed in"
                    + " the local profile (and never together with prod): invitations must ask for the OTP");
        }
    }

    @Bean
    KeycloakAdmin keycloakAdmin(KeycloakAdminProperties properties, DentasoftUrls urls) {
        return new RestKeycloakAdmin(properties, urls);
    }
}
