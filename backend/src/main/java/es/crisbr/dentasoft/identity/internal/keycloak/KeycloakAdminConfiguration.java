package es.crisbr.dentasoft.identity.internal.keycloak;

import es.crisbr.dentasoft.shared.DentasoftUrls;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * The {@link KeycloakAdmin} of the application. Building it asks Keycloak for nothing: the first token is requested on
 * the first call, so the application starts while Keycloak is down.
 *
 * <p>It refuses to start if invitations would not ask for the OTP ({@code
 * dentasoft.keycloak-admin.invitation-configure-otp=false}) unless {@code local} is the only profile: never with no
 * profile, another one, or {@code local} next to any other (staging, prod, test…), however the property got there, a
 * file or an environment variable (M02-T12). The profiles are the active ones, or the default ones when none is
 * active, as Spring uses them.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KeycloakAdminProperties.class)
class KeycloakAdminConfiguration {

    private static final List<String> ONLY_LOCAL = List.of("local");

    KeycloakAdminConfiguration(KeycloakAdminProperties properties, Environment environment) {
        if (!properties.invitationConfigureOtp() && !ONLY_LOCAL.equals(profiles(environment))) {
            throw new IllegalStateException(
                    "dentasoft.keycloak-admin.invitation-configure-otp=false is only allowed when"
                            + " local is the only profile: invitations must ask for the OTP");
        }
    }

    /** The profiles Spring uses: the active ones, or the default ones when none is active. */
    private static List<String> profiles(Environment environment) {
        String[] active = environment.getActiveProfiles();
        return List.of(active.length > 0 ? active : environment.getDefaultProfiles());
    }

    @Bean
    KeycloakAdmin keycloakAdmin(KeycloakAdminProperties properties, DentasoftUrls urls) {
        return new RestKeycloakAdmin(properties, urls);
    }
}
