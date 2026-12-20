package app.dentasoft.scheduling.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.scheduling.BlockReason;
import app.dentasoft.scheduling.BlockScope;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.SQLRestriction;
import org.jspecify.annotations.Nullable;

/**
 * A period when a practitioner, a room or the whole clinic is not available ({@code availability_block}, V031, ADR
 * 0040). It happens once, so it is a pair of instants. Its reason is a closed list: no personal data. Its scope,
 * practitioner and room never change; it is removed, not deleted. It cancels no appointment.
 */
@Entity
@SQLRestriction("deleted_at IS NULL")
@AuditedEntity(AuditEntityType.AVAILABILITY_BLOCK)
@Table(name = "availability_block")
public class AvailabilityBlock extends TenantScopedEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "scope", nullable = false, length = 20, updatable = false)
    private BlockScope scope;

    @Column(name = "practitioner_role_id", updatable = false)
    private @Nullable UUID practitionerRoleId;

    @Column(name = "location_id", updatable = false)
    private @Nullable UUID locationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false, length = 20)
    private BlockReason reason;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    @Column(name = "deleted_by")
    private @Nullable UUID deletedBy;

    protected AvailabilityBlock() {}

    private AvailabilityBlock(
            BlockScope scope,
            @Nullable UUID practitionerRoleId,
            @Nullable UUID locationId,
            BlockReason reason,
            Instant startsAt,
            Instant endsAt) {
        this.scope = scope;
        this.practitionerRoleId = practitionerRoleId;
        this.locationId = locationId;
        change(reason, startsAt, endsAt);
    }

    public static AvailabilityBlock ofPractitioner(
            UUID practitionerRoleId, BlockReason reason, Instant startsAt, Instant endsAt) {
        return new AvailabilityBlock(
                BlockScope.PRACTITIONER,
                Objects.requireNonNull(practitionerRoleId, "practitionerRoleId"),
                null,
                reason,
                startsAt,
                endsAt);
    }

    public static AvailabilityBlock ofRoom(UUID locationId, BlockReason reason, Instant startsAt, Instant endsAt) {
        return new AvailabilityBlock(
                BlockScope.ROOM, null, Objects.requireNonNull(locationId, "locationId"), reason, startsAt, endsAt);
    }

    public static AvailabilityBlock ofClinic(BlockReason reason, Instant startsAt, Instant endsAt) {
        return new AvailabilityBlock(BlockScope.CLINIC, null, null, reason, startsAt, endsAt);
    }

    public final void change(BlockReason reason, Instant startsAt, Instant endsAt) {
        this.reason = Objects.requireNonNull(reason, "reason");
        this.startsAt = Objects.requireNonNull(startsAt, "startsAt");
        this.endsAt = Objects.requireNonNull(endsAt, "endsAt");
    }

    /** Gives the time back to the agenda; the row stays, so the audit log can point to it. */
    public void remove(UUID by, Instant at) {
        this.deletedBy = Objects.requireNonNull(by, "by");
        this.deletedAt = Objects.requireNonNull(at, "at");
    }

    public BlockScope getScope() {
        return scope;
    }

    /** Only for {@link BlockScope#PRACTITIONER}. */
    public @Nullable UUID getPractitionerRoleId() {
        return practitionerRoleId;
    }

    /** Only for {@link BlockScope#ROOM}. */
    public @Nullable UUID getLocationId() {
        return locationId;
    }

    public BlockReason getReason() {
        return reason;
    }

    public Instant getStartsAt() {
        return startsAt;
    }

    /** Not included. */
    public Instant getEndsAt() {
        return endsAt;
    }

    public boolean isRemoved() {
        return deletedAt != null;
    }
}
