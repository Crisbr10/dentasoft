package app.dentasoft.patients.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;
import org.jspecify.annotations.Nullable;

/**
 * The record of a blocked patient, and later of their destruction ({@code patient_erasure}, V030, ADR 0039): only
 * identifiers, dates and the legal basis, never personal data, so it outlives the patient. The application inserts it
 * when it blocks the patient; {@code destroy_patient} completes it.
 *
 * <p>The database writes when and by whom the patient was blocked, from the transaction, and refuses a record whose
 * retention period has not expired: those two columns are read back after the insert.
 */
@Entity
@AuditedEntity(AuditEntityType.PATIENT_ERASURE)
@Table(name = "patient_erasure")
public class PatientErasure extends TenantScopedEntity {

    /** The only legal basis today: the retention period expired (Ley 41/2002, art. 17; art. 32 LOPDGDD). */
    public static final String RETENTION_EXPIRED = "RETENTION_EXPIRED";

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "legal_basis", nullable = false, updatable = false, length = 30)
    private String legalBasis;

    @Column(name = "last_care_date", nullable = false, updatable = false)
    private LocalDate lastCareDate;

    @Column(name = "retention_years", nullable = false, updatable = false)
    private int retentionYears;

    @Column(name = "eligible_from", nullable = false, updatable = false)
    private LocalDate eligibleFrom;

    @Generated(event = EventType.INSERT)
    @Column(name = "blocked_at", insertable = false, updatable = false)
    private Instant blockedAt;

    @Generated(event = EventType.INSERT)
    @Column(name = "blocked_by", insertable = false, updatable = false)
    private UUID blockedBy;

    @Column(name = "blocking_months", insertable = false, updatable = false)
    private @Nullable Integer blockingMonths;

    @Column(name = "destroyed_at", insertable = false, updatable = false)
    private @Nullable Instant destroyedAt;

    @Column(name = "destroyed_by", insertable = false, updatable = false)
    private @Nullable UUID destroyedBy;

    protected PatientErasure() {}

    public PatientErasure(UUID patientId, LocalDate lastCareDate, int retentionYears, LocalDate eligibleFrom) {
        this.patientId = patientId;
        this.legalBasis = RETENTION_EXPIRED;
        this.lastCareDate = lastCareDate;
        this.retentionYears = retentionYears;
        this.eligibleFrom = eligibleFrom;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public String getLegalBasis() {
        return legalBasis;
    }

    public LocalDate getLastCareDate() {
        return lastCareDate;
    }

    public int getRetentionYears() {
        return retentionYears;
    }

    public LocalDate getEligibleFrom() {
        return eligibleFrom;
    }

    public Instant getBlockedAt() {
        return blockedAt;
    }

    public UUID getBlockedBy() {
        return blockedBy;
    }

    public @Nullable Integer getBlockingMonths() {
        return blockingMonths;
    }

    public @Nullable Instant getDestroyedAt() {
        return destroyedAt;
    }

    public @Nullable UUID getDestroyedBy() {
        return destroyedBy;
    }

    public boolean isDestroyed() {
        return destroyedAt != null;
    }
}
