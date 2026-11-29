package es.crisbr.dentasoft.identity.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Preferences in the active clinic. Hibernate only shows the clinic's rows, and Row Level Security only the signed-in
 * user's among them (V015): a lookup by another user's id finds nothing.
 */
public interface UserClinicPreferenceRepository extends JpaRepository<UserClinicPreference, UUID> {

    /** The row of {@code userId} in the active clinic: there is at most one (V015). */
    Optional<UserClinicPreference> findByUserId(UUID userId);
}
