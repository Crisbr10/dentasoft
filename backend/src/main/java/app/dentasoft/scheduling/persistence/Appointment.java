package app.dentasoft.scheduling.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.VisitType;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An appointment of a patient with a practitioner in a treatment room ({@code appointment}, V027, ADR 0037). The
 * database refuses two active appointments that overlap with the same practitioner or in the same room. Its patient
 * never changes, and it is never deleted: it is cancelled.
 *
 * <p>No {@code toString()}: the reason and the notes are clinical data.
 */
@Entity
@AuditedEntity(AuditEntityType.APPOINTMENT)
@Table(name = "appointment")
public class Appointment extends TenantScopedEntity {

    /** The exclusion constraints that refuse an overlap: with the same practitioner, and in the same room. */
    public static final Set<String> OVERLAP_CONSTRAINTS =
            Set.of("appointment_practitioner_overlap_excl", "appointment_location_overlap_excl");

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "practitioner_role_id", nullable = false)
    private UUID practitionerRoleId;

    @Column(name = "location_id", nullable = false)
    private UUID locationId;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AppointmentStatus status = AppointmentStatus.SCHEDULED;

    @Enumerated(EnumType.STRING)
    @Column(name = "visit_type", nullable = false, length = 20)
    private VisitType visitType;

    @Convert(converter = EncryptedColumns.AppointmentReason.class)
    @Column(name = "reason")
    private @Nullable String reason;

    @Convert(converter = EncryptedColumns.AppointmentNotes.class)
    @Column(name = "notes")
    private @Nullable String notes;

    protected Appointment() {}

    /** A new appointment, {@link AppointmentStatus#SCHEDULED}. */
    public Appointment(
            UUID patientId,
            UUID practitionerRoleId,
            UUID locationId,
            Instant startsAt,
            Instant endsAt,
            VisitType visitType,
            @Nullable String reason,
            @Nullable String notes) {
        this.patientId = Objects.requireNonNull(patientId, "patientId");
        this.visitType = Objects.requireNonNull(visitType, "visitType");
        this.reason = reason;
        this.notes = notes;
        moveTo(practitionerRoleId, locationId, startsAt, endsAt);
    }

    /** Gives it another practitioner, room or time. */
    public final void moveTo(UUID practitionerRoleId, UUID locationId, Instant startsAt, Instant endsAt) {
        this.practitionerRoleId = Objects.requireNonNull(practitionerRoleId, "practitionerRoleId");
        this.locationId = Objects.requireNonNull(locationId, "locationId");
        this.startsAt = Objects.requireNonNull(startsAt, "startsAt");
        this.endsAt = Objects.requireNonNull(endsAt, "endsAt");
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getPractitionerRoleId() {
        return practitionerRoleId;
    }

    public UUID getLocationId() {
        return locationId;
    }

    public Instant getStartsAt() {
        return startsAt;
    }

    /** Not included: another appointment may start at this instant. */
    public Instant getEndsAt() {
        return endsAt;
    }

    public AppointmentStatus getStatus() {
        return status;
    }

    public VisitType getVisitType() {
        return visitType;
    }

    /** Clinical data. Never log it. */
    public @Nullable String getReason() {
        return reason;
    }

    /** Clinical data. Never log it. */
    public @Nullable String getNotes() {
        return notes;
    }
}
