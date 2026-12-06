package es.crisbr.dentasoft.platform.persistence;

import es.crisbr.dentasoft.identity.ClinicRole;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * A membership that includes {@code ADMIN_CLINICA}, as the platform sees it (M02-T11, V013, V018): the only memberships
 * it can read, and only the columns it may. Besides {@code ADMIN_CLINICA} it may carry {@code ODONTOLOGO} or
 * {@code HIGIENISTA}, for the dentist or hygienist who owns the clinic (M02-T13); never another role. It creates the clinic's first one, pending, and cancels it or makes it active again while it
 * is pending; the invited person accepts it through the application ({@code identity}), never the platform.
 *
 * <p>The mapping follows the grants of V013, so Hibernate never asks for more:
 *
 * <ul>
 *   <li>{@code tenant_id} and {@code user_id} are written once; {@code accepted_at} is only read;
 *   <li>the audit columns are written and never read, except {@code updated_at}: their {@code SELECT} is {@code NULL}
 *       instead of the column, which the platform may not select. Their getters are therefore absent;
 *   <li>an update writes {@code roles}, {@code active}, {@code updated_at}, {@code updated_by} and {@code version},
 *       nothing else: inviting the same person again may change the roles of the invitation.
 * </ul>
 */
@Entity(name = "PlatformAdminMembership")
@Table(name = "clinic_membership")
@EntityListeners(AuditingEntityListener.class)
public class PlatformAdminMembership {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private @Nullable UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID clinicId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    /** As in {@code identity.persistence.ClinicMembership}: names in {@link ClinicRole}'s order, each once. */
    @Column(name = "roles", nullable = false)
    private String[] roles = {ClinicRole.ADMIN_CLINICA.name()};

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "accepted_at", insertable = false, updatable = false)
    private @Nullable OffsetDateTime acceptedAt;

    @Version
    @Column(name = "version", nullable = false)
    private @Nullable Long version;

    @CreatedDate
    @ColumnTransformer(read = "NULL")
    @Column(name = "created_at", nullable = false, updatable = false)
    private @Nullable Instant createdAt;

    @CreatedBy
    @ColumnTransformer(read = "NULL")
    @Column(name = "created_by", updatable = false)
    private @Nullable UUID createdBy;

    /** Read too: for a pending invitation, when it was sent (V013). */
    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private @Nullable Instant updatedAt;

    @LastModifiedBy
    @ColumnTransformer(read = "NULL")
    @Column(name = "updated_by")
    private @Nullable UUID updatedBy;

    protected PlatformAdminMembership() {
        // For Hibernate.
        clinicId = new UUID(0L, 0L);
        userId = clinicId;
    }

    /**
     * A new invitation of {@code userId} as administrator of {@code clinicId}, active and pending, with {@code
     * ADMIN_CLINICA} plus {@code extraRoles}.
     *
     * @throws IllegalArgumentException if {@code extraRoles} has a role other than {@code ODONTOLOGO} or {@code
     *     HIGIENISTA} (V018's platform_insert would refuse it anyway)
     */
    public PlatformAdminMembership(UUID clinicId, UUID userId, Set<ClinicRole> extraRoles) {
        this.clinicId = clinicId;
        this.userId = userId;
        this.roles = names(extraRoles);
    }

    public @Nullable UUID getId() {
        return id;
    }

    public UUID getClinicId() {
        return clinicId;
    }

    public UUID getUserId() {
        return userId;
    }

    /** Its roles: always {@code ADMIN_CLINICA}, and maybe {@code ODONTOLOGO} or {@code HIGIENISTA}. */
    public Set<ClinicRole> getRoles() {
        return ClinicRole.setOf(Arrays.stream(roles).map(ClinicRole::valueOf).toList());
    }

    public boolean isActive() {
        return active;
    }

    /** Whether its user has accepted the invitation: then the platform can no longer change it. */
    public boolean isAccepted() {
        return acceptedAt != null;
    }

    /** When its user accepted the invitation; {@code null} while it is pending. */
    public @Nullable OffsetDateTime getAcceptedAt() {
        return acceptedAt;
    }

    /**
     * When it last changed. For an active, pending membership that is when the invitation was sent (created or made
     * active again): nothing else changes a pending membership, and resending the email does not.
     */
    public @Nullable Instant getUpdatedAt() {
        return updatedAt;
    }

    public @Nullable Long getVersion() {
        return version;
    }

    /** Cancels the pending invitation: the membership stays, inactive, as every ended membership does (V007). */
    public void cancel() {
        this.active = false;
    }

    /**
     * Invites the same person again, after cancelling, with {@code ADMIN_CLINICA} plus {@code extraRoles}: the
     * membership becomes active and is still pending.
     *
     * @throws IllegalArgumentException as the constructor
     */
    public void reactivate(Set<ClinicRole> extraRoles) {
        this.roles = names(extraRoles);
        this.active = true;
    }

    /** The roles a first administrator may have besides {@code ADMIN_CLINICA} (V018's platform_insert). */
    public static final Set<ClinicRole> EXTRA_ROLES = Set.of(ClinicRole.ODONTOLOGO, ClinicRole.HIGIENISTA);

    private static String[] names(Set<ClinicRole> extraRoles) {
        if (!EXTRA_ROLES.containsAll(extraRoles)) {
            throw new IllegalArgumentException("A first administrator may only add ODONTOLOGO or HIGIENISTA");
        }
        Set<ClinicRole> all = new HashSet<>(extraRoles);
        all.add(ClinicRole.ADMIN_CLINICA);
        return ClinicRole.setOf(all).stream().map(ClinicRole::name).toArray(String[]::new);
    }
}
