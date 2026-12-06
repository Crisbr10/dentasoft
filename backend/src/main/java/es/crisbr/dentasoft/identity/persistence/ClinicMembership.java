package es.crisbr.dentasoft.identity.persistence;

import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedEntity;
import es.crisbr.dentasoft.audit.RecordedByDatabase;
import es.crisbr.dentasoft.identity.ClinicRole;
import es.crisbr.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a user is in the active clinic ({@code clinic_membership}, V007): one or more roles (V018, M02-T13), one
 * membership per user and clinic. Memberships come with the
 * invitations of M02-T05, pending until their user accepts them; no one can create their own. Never deleted: a membership that ends is made inactive, and an
 * inactive membership grants nothing until an administrator invites the person again.
 *
 * <p>Every insert, change of roles and deactivation is recorded in {@code audit_log}.
 */
@Entity
@AuditedEntity(AuditEntityType.CLINIC_MEMBERSHIP)
@Table(name = "clinic_membership")
public class ClinicMembership extends TenantScopedEntity {

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    /**
     * The roles' names in {@link ClinicRole}'s order, each once: the only order {@code clinic_roles_valid} (V018)
     * accepts. An array, not a set, so Hibernate compares it by content when checking whether it changed; it is
     * replaced, never changed in place. Its changes are recorded by the database, with the roles before and after
     * ({@code clinic_membership_roles_audit}, V018).
     */
    @RecordedByDatabase
    @Column(name = "roles", nullable = false)
    private String[] roles;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    /** When the user accepted the invitation; {@code null} while it is pending, and then it grants nothing (V009). */
    @Column(name = "accepted_at")
    private @Nullable OffsetDateTime acceptedAt;

    protected ClinicMembership() {}

    public ClinicMembership(UUID userId, Set<ClinicRole> roles) {
        this.userId = userId;
        this.roles = names(roles);
    }

    public UUID getUserId() {
        return userId;
    }

    /** Its roles, at least one, iterating in {@link ClinicRole}'s order. */
    public Set<ClinicRole> getRoles() {
        return ClinicRole.setOf(Arrays.stream(roles).map(ClinicRole::valueOf).toList());
    }

    public boolean hasRole(ClinicRole role) {
        return Arrays.asList(roles).contains(role.name());
    }

    /** @throws IllegalArgumentException if {@code roles} is empty */
    public void setRoles(Set<ClinicRole> roles) {
        this.roles = names(roles);
    }

    public boolean isActive() {
        return active;
    }

    public void deactivate() {
        this.active = false;
    }

    /** Whether its user has accepted the invitation: only then does the membership grant anything. */
    public boolean isAccepted() {
        return acceptedAt != null;
    }

    /**
     * Makes an inactive membership active again, with {@code roles}, and pending: what inviting the person again does
     * (M02-T05). They accept it again before it grants anything.
     */
    public void reactivate(Set<ClinicRole> roles) {
        this.roles = names(roles);
        this.active = true;
        this.acceptedAt = null;
    }

    /** Its user accepts the invitation. Only they may, once (V009). */
    public void accept(OffsetDateTime when) {
        this.acceptedAt = when;
    }

    private static String[] names(Set<ClinicRole> roles) {
        return ClinicRole.setOf(roles).stream().map(ClinicRole::name).toArray(String[]::new);
    }
}
