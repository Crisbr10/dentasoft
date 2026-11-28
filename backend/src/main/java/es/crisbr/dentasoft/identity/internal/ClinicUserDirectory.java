package es.crisbr.dentasoft.identity.internal;

import es.crisbr.dentasoft.identity.internal.keycloak.KeycloakAdmin;
import es.crisbr.dentasoft.identity.internal.keycloak.KeycloakUser;
import es.crisbr.dentasoft.identity.persistence.ClinicMembership;
import es.crisbr.dentasoft.identity.persistence.ClinicMembershipRepository;
import es.crisbr.dentasoft.shared.UserDirectory;
import es.crisbr.dentasoft.shared.UserDirectoryUnavailableException;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link UserDirectory} over the active clinic's memberships and Keycloak: the database says who belongs or belonged
 * to the clinic and accepted its invitation, and Keycloak gives their name and email, one request per person.
 *
 * <p>The memberships are read in a read-only transaction of their own, which ends before Keycloak is called. The lookup
 * ends at the first failure of any kind, or once {@link #LOOKUP_BUDGET} has gone by: a slow Keycloak would otherwise
 * keep the caller waiting for each person in turn.
 */
@Service
class ClinicUserDirectory implements UserDirectory {

    /** How long a whole lookup may take before it gives up, whatever the timeouts of each request. */
    static final Duration LOOKUP_BUDGET = Duration.ofSeconds(5);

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
        return lookUp(keycloak, acceptedMembers(userIds), System::nanoTime, LOOKUP_BUDGET);
    }

    /**
     * The profiles Keycloak has for {@code userIds}, asked one by one.
     *
     * @param nanoTime the clock the budget is measured with
     * @throws UserDirectoryUnavailableException at the first failure, or once {@code budget} has gone by
     */
    static Map<UUID, UserProfile> lookUp(
            KeycloakAdmin keycloak, Collection<UUID> userIds, LongSupplier nanoTime, Duration budget) {
        long deadline = nanoTime.getAsLong() + budget.toNanos();
        Map<UUID, UserProfile> profiles = new LinkedHashMap<>();
        for (UUID userId : userIds) {
            if (nanoTime.getAsLong() - deadline > 0) {
                throw new UserDirectoryUnavailableException(new TimeoutException("Lookup budget exhausted"));
            }
            Optional<KeycloakUser> user;
            try {
                user = keycloak.findUser(userId);
            } catch (RuntimeException failure) {
                // Any failure: the callers only show names, and go on without them.
                throw new UserDirectoryUnavailableException(failure);
            }
            user.flatMap(ClinicUserDirectory::profile).ifPresent(profile -> profiles.put(userId, profile));
        }
        return profiles;
    }

    /** The name and the email, leaving out whatever the person never set; nothing if they set neither. */
    static Optional<UserProfile> profile(KeycloakUser user) {
        String name = Stream.of(user.firstName(), user.lastName())
                .map(ClinicUserDirectory::text)
                .filter(Objects::nonNull)
                .collect(Collectors.joining(" "));
        String email = text(user.email());
        if (name.isEmpty() && email == null) {
            return Optional.empty();
        }
        return Optional.of(new UserProfile(name.isEmpty() ? null : name, email));
    }

    private static @Nullable String text(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private List<UUID> acceptedMembers(Set<UUID> userIds) {
        List<UUID> accepted = readOnly.execute(status -> memberships.findByUserIdIn(userIds).stream()
                .filter(ClinicMembership::isAccepted)
                .map(ClinicMembership::getUserId)
                .toList());
        return Objects.requireNonNullElse(accepted, List.of());
    }
}
