package es.crisbr.dentasoft.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import es.crisbr.dentasoft.identity.internal.keycloak.KeycloakAdmin;
import es.crisbr.dentasoft.identity.internal.keycloak.KeycloakUnavailableException;
import es.crisbr.dentasoft.identity.internal.keycloak.KeycloakUser;
import es.crisbr.dentasoft.shared.UserDirectory.UserProfile;
import es.crisbr.dentasoft.shared.UserDirectoryUnavailableException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * How {@link ClinicUserDirectory} asks Keycloak: names without the parts a person never set, and a lookup that gives
 * up at the first failure of any kind or once its budget is spent. Who is looked up at all (only accepted members of
 * the clinic) is covered through the API ({@code AuditLogApiTests}).
 */
class ClinicUserDirectoryTests {

    private static final Duration BUDGET = Duration.ofSeconds(5);

    private final KeycloakAdmin keycloak = mock(KeycloakAdmin.class);
    private final AtomicLong nanos = new AtomicLong();

    @Test
    void namesLeaveOutWhatThePersonNeverSet() {
        assertThat(ClinicUserDirectory.profile(user("Ana", "Pruebas", "ana@clinica-a.test")))
                .hasValueSatisfying(profile -> {
                    assertThat(profile.name()).isEqualTo("Ana Pruebas");
                    assertThat(profile.email()).isEqualTo("ana@clinica-a.test");
                });
        assertThat(ClinicUserDirectory.profile(user(null, "Pruebas", "ana@clinica-a.test")))
                .map(UserProfile::name)
                .hasValue("Pruebas");
        assertThat(ClinicUserDirectory.profile(user(" ", null, "ana@clinica-a.test")))
                .hasValueSatisfying(profile -> assertThat(profile.name()).isNull());
        assertThat(ClinicUserDirectory.profile(user("Ana", null, null)))
                .hasValueSatisfying(profile -> assertThat(profile.email()).isNull());
        assertThat(ClinicUserDirectory.profile(user(null, null, null))).isEmpty();
    }

    @Test
    void looksUpEachPersonAndSkipsThoseKeycloakDoesNotKnow() {
        UUID known = UUID.randomUUID();
        UUID gone = UUID.randomUUID();
        when(keycloak.findUser(known)).thenReturn(Optional.of(user("Ana", "Pruebas", "ana@clinica-a.test")));
        when(keycloak.findUser(gone)).thenReturn(Optional.empty());

        assertThat(ClinicUserDirectory.lookUp(keycloak, List.of(known, gone), nanos::get, BUDGET))
                .containsOnlyKeys(known);
    }

    /** Not only the failures Keycloak's client documents: whatever goes wrong, the caller goes on without names. */
    @Test
    void anyFailureEndsTheLookup() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(keycloak.findUser(first)).thenThrow(new IllegalStateException("unexpected"));

        assertThatThrownBy(() -> ClinicUserDirectory.lookUp(keycloak, List.of(first, second), nanos::get, BUDGET))
                .isInstanceOf(UserDirectoryUnavailableException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        verify(keycloak).findUser(first);
        verifyNoMoreInteractions(keycloak);

        doThrow(new KeycloakUnavailableException("lookup", new RuntimeException()))
                .when(keycloak)
                .findUser(first);
        assertThatThrownBy(() -> ClinicUserDirectory.lookUp(keycloak, List.of(first), nanos::get, BUDGET))
                .isInstanceOf(UserDirectoryUnavailableException.class);
    }

    /** A Keycloak that answers, but slowly, does not keep the caller waiting for every person in turn. */
    @Test
    void aSlowKeycloakEndsTheLookupOnceTheBudgetIsSpent() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(keycloak.findUser(first)).thenAnswer(invocation -> {
            nanos.addAndGet(BUDGET.plusMillis(1).toNanos());
            return Optional.of(user("Ana", "Pruebas", "ana@clinica-a.test"));
        });

        assertThatThrownBy(() -> ClinicUserDirectory.lookUp(keycloak, List.of(first, second), nanos::get, BUDGET))
                .isInstanceOf(UserDirectoryUnavailableException.class);
        verify(keycloak).findUser(first);
        verifyNoMoreInteractions(keycloak);
    }

    /** Keycloak may answer without any of the three, whatever the record says. */
    private static KeycloakUser user(@Nullable String firstName, @Nullable String lastName, @Nullable String email) {
        return new KeycloakUser(UUID.randomUUID(), email, firstName, lastName, true, true, List.of());
    }
}
