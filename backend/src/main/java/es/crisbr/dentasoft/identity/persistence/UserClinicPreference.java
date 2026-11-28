package es.crisbr.dentasoft.identity.persistence;

import es.crisbr.dentasoft.identity.AgendaView;
import es.crisbr.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A user's preferences in the active clinic ({@code user_clinic_preference}, V015): at most one row per user and
 * clinic, which only that user reads and changes (the restrictive {@code own_preferences} policy). A {@code null} means
 * the user has not chosen, and the clinic's default applies. Never deleted: going back to the defaults clears the
 * values.
 */
@Entity
@Table(name = "user_clinic_preference")
public class UserClinicPreference extends TenantScopedEntity {

    /** Name of the unique constraint that gives a user at most one row per clinic, as in V015. */
    public static final String USER_KEY = "user_clinic_preference_tenant_id_user_id_key";

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "agenda_view", length = 10)
    private @Nullable AgendaView agendaView;

    @Column(name = "default_practitioner_id")
    private @Nullable UUID defaultPractitionerId;

    @Column(name = "default_location_id")
    private @Nullable UUID defaultLocationId;

    protected UserClinicPreference() {}

    public UserClinicPreference(UUID userId) {
        this.userId = userId;
    }

    public UUID getUserId() {
        return userId;
    }

    public @Nullable AgendaView getAgendaView() {
        return agendaView;
    }

    public void setAgendaView(@Nullable AgendaView agendaView) {
        this.agendaView = agendaView;
    }

    public @Nullable UUID getDefaultPractitionerId() {
        return defaultPractitionerId;
    }

    public void setDefaultPractitionerId(@Nullable UUID defaultPractitionerId) {
        this.defaultPractitionerId = defaultPractitionerId;
    }

    public @Nullable UUID getDefaultLocationId() {
        return defaultLocationId;
    }

    public void setDefaultLocationId(@Nullable UUID defaultLocationId) {
        this.defaultLocationId = defaultLocationId;
    }
}
