package app.dentasoft.scheduling.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.audit.RecordedByDatabase;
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
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * An appointment of a patient with a practitioner, in a treatment room or still without one ({@code appointment}, V027
 * and V028, ADR 0037 and ADR 0038). The database refuses two active appointments that overlap in the same room, or with
 * the same practitioner unless one of them is marked as a special case. Its patient never changes, and it is never
 * deleted: it is cancelled.
 *
 * <p>Only {@code AppointmentWriter} creates and changes it, as it also checks what the database alone does not ({@code
 * AppointmentWritesTests}).
 *
 * <p>No {@code toString()}: the reasons and the notes are clinical data.
 */
@Entity
// The rows of a blocked patient are gone with the patient (M04-T08, ADR 0039).
@SQLRestriction("NOT patient_is_blocked(tenant_id, patient_id)")
@AuditedEntity(AuditEntityType.APPOINTMENT)
@Table(name = "appointment")
public class Appointment extends TenantScopedEntity {

    /** The exclusion constraint that refuses two unmarked appointments of a practitioner that overlap. */
    public static final String PRACTITIONER_OVERLAP = "appointment_practitioner_overlap_excl";

    /** The exclusion constraint that refuses two appointments that overlap in a room. */
    public static final String ROOM_OVERLAP = "appointment_location_overlap_excl";

    /** The unique index that refuses a second appointment with the same key in a clinic (V032). */
    public static final String IDEMPOTENCY_KEY_UNIQUE = "appointment_tenant_id_idempotency_key_idx";

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "practitioner_role_id", nullable = false)
    private UUID practitionerRoleId;

    @Column(name = "location_id")
    private @Nullable UUID locationId;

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

    @Column(name = "special_case", nullable = false)
    private boolean specialCase;

    @Convert(converter = EncryptedColumns.AppointmentSpecialCaseReason.class)
    @Column(name = "special_case_reason")
    private @Nullable String specialCaseReason;

    @Column(name = "special_case_marked_by")
    private @Nullable UUID specialCaseMarkedBy;

    /** Changes every time it is marked, marked again or cleared: the database records it with its own subtype (V028). */
    @RecordedByDatabase
    @Column(name = "special_case_marked_at")
    private @Nullable Instant specialCaseMarkedAt;

    @Column(name = "idempotency_key", updatable = false)
    private @Nullable UUID idempotencyKey;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "idempotency_fingerprint", length = 64, updatable = false)
    private @Nullable String idempotencyFingerprint;

    protected Appointment() {}

    /** A new appointment, {@link AppointmentStatus#SCHEDULED}. */
    public Appointment(
            UUID patientId,
            UUID practitionerRoleId,
            @Nullable UUID locationId,
            Instant startsAt,
            Instant endsAt,
            VisitType visitType,
            @Nullable String reason,
            @Nullable String notes) {
        this.patientId = Objects.requireNonNull(patientId, "patientId");
        this.visitType = Objects.requireNonNull(visitType, "visitType");
        this.locationId = locationId;
        this.reason = reason;
        this.notes = notes;
        moveTo(practitionerRoleId, startsAt, endsAt);
    }

    /** Keeps which request gives it, before it is stored: nothing changes it afterwards (V032). */
    public void givenBy(UUID idempotencyKey, String fingerprint) {
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        this.idempotencyFingerprint = Objects.requireNonNull(fingerprint, "fingerprint");
    }

    /** Gives it another practitioner or time. */
    public final void moveTo(UUID practitionerRoleId, Instant startsAt, Instant endsAt) {
        this.practitionerRoleId = Objects.requireNonNull(practitionerRoleId, "practitionerRoleId");
        this.startsAt = Objects.requireNonNull(startsAt, "startsAt");
        this.endsAt = Objects.requireNonNull(endsAt, "endsAt");
    }

    /** Gives it another room, or none. */
    public void assignLocation(@Nullable UUID locationId) {
        this.locationId = locationId;
    }

    /** Whether the change is allowed is {@code AppointmentTransitions}'. */
    public void setStatus(AppointmentStatus status) {
        this.status = Objects.requireNonNull(status, "status");
    }

    /** Lets it overlap other appointments of its practitioner, never of its room. */
    public void markSpecialCase(String reason, UUID markedBy, Instant markedAt) {
        this.specialCase = true;
        this.specialCaseReason = Objects.requireNonNull(reason, "reason");
        this.specialCaseMarkedBy = Objects.requireNonNull(markedBy, "markedBy");
        this.specialCaseMarkedAt = Objects.requireNonNull(markedAt, "markedAt");
    }

    public void clearSpecialCase() {
        this.specialCase = false;
        this.specialCaseReason = null;
        this.specialCaseMarkedBy = null;
        this.specialCaseMarkedAt = null;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getPractitionerRoleId() {
        return practitionerRoleId;
    }

    /** {@code null} while it has no room. */
    public @Nullable UUID getLocationId() {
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

    /** Whether it may overlap other appointments of its practitioner. */
    public boolean isSpecialCase() {
        return specialCase;
    }

    /** Free text. Never log it. {@code null} unless it is a special case. */
    public @Nullable String getSpecialCaseReason() {
        return specialCaseReason;
    }

    /** What the request that gave it asked for ({@code BookingFingerprints}); {@code null} before V032. */
    public @Nullable String getIdempotencyFingerprint() {
        return idempotencyFingerprint;
    }

    public @Nullable UUID getSpecialCaseMarkedBy() {
        return specialCaseMarkedBy;
    }

    public @Nullable Instant getSpecialCaseMarkedAt() {
        return specialCaseMarkedAt;
    }
}
