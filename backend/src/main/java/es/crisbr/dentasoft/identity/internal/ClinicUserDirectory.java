package es.crisbr.dentasoft.identity.internal;

import es.crisbr.dentasoft.identity.internal.keycloak.KeycloakAdmin;
import es.crisbr.dentasoft.identity.internal.keycloak.KeycloakAdminException;
import es.crisbr.dentasoft.identity.internal.keycloak.KeycloakUnavailableException;
import es.crisbr.dentasoft.identity.internal.keycloak.KeycloakUser;
import es.crisbr.dentasoft.identity.persistence.ClinicMembership;
import es.crisbr.dentasoft.identity.persistence.ClinicMembershipRepository;
import es.crisbr.dentasoft.shared.UserDirectory;
import es.crisbr.dentasoft.shared.UserDirectoryUnavailableException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link UserDirectory} over the active clinic's memberships and Keycloak: the database says who belongs or belonged
 * to the clinic and accepted its invitation, and Keycloak gives their name and email, one request per person.
 *
 * <p>The memberships are read in a read-only transaction of their own, which ends before Keycloak is called. The first
 * failure of Keycloak ends the lookup: waiting for every other person in turn would only make the caller wait longer.
 */
@Service
class ClinicUserDirectory implements UserDirectory {

    private final ClinicMembershipRepository memberships;
    private final KeycloakAdmin keycloak;
    private final TransactionTemplate readOnly;

    ClinicUserDirectory(
            ClinicMembershipRepository memberships,
            KeycloakAdmin keycloak,
            PlatformTransactionManager transactionManager) {
        this.memberships = memberships;
        this.keycloak = keycloak;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public Map<UUID, UserProfile> profiles(Set<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> known = acceptedMembers(userIds);
        Map<UUID, UserProfile> profiles = new LinkedHashMap<>();
        try {
            for (UUID userId : known) {
                keycloak.findUser(userId).map(ClinicUserDirectory::profile).ifPresent(p -> profiles.put(userId, p));
            }
        } catch (KeycloakUnavailableException | KeycloakAdminException unavailable) {
            throw new UserDirectoryUnavailableException(unavailable);
        }
        return profiles;
    }

    private List<UUID> acceptedMembers(Set<UUID> userIds) {
        List<UUID> accepted = readOnly.execute(status -> memberships.findByUserIdIn(userIds).stream()
                .filter(ClinicMembership::isAccepted)
                .map(ClinicMembership::getUserId)
                .toList());
        return Optional.ofNullable(accepted).orElse(List.of());
    }

    private static UserProfile profile(KeycloakUser user) {
        return new UserProfile((user.firstName() + " " + user.lastName()).strip(), user.email());
    }
}
