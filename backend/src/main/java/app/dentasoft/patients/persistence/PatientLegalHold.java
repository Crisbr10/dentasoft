package app.dentasoft.patients.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.patients.LegalHoldReason;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A legal hold on a patient ({@code patient_legal_hold}, V030, ADR 0039): while it is active (not released) the
 * patient is neither blocked nor destroyed, whatever their retention period. Placed and released, never edited nor
 * deleted. Who placed it and when are its {@code createdBy} and {@code createdAt}.
 *
 * <p>No {@code toString()}: the note is about the patient.
 */
@Entity
@AuditedEntity(AuditEntityType.PATIENT_LEGAL_HOLD)
@Table(name = "patient_legal_hold")
public class PatientLegalHold extends TenantScopedEntity {

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false, updatable = false, length = 30)
    private LegalHoldReason reason;

    @Convert(converter = EncryptedColumns.PatientLegalHoldNote.class)
    @Column(name = "note", nullable = false, updatable = false)
    private String note;

    @Column(name = "released_at")
    private @Nullable Instant releasedAt;

    @Column(name = "released_by")
    private @Nullable UUID releasedBy;

    protected PatientLegalHold() {}

    public PatientLegalHold(UUID patientId, LegalHoldReason reason, String note) {
        this.patientId = patientId;
        this.reason = reason;
        this.note = note;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public LegalHoldReason getReason() {
        return reason;
    }

    public String getNote() {
        return note;
    }

    public @Nullable Instant getReleasedAt() {
        return releasedAt;
    }

    public @Nullable UUID getReleasedBy() {
        return releasedBy;
    }

    public boolean isActive() {
        return releasedAt == null;
    }

    /** Releases the hold: the patient may be blocked and destroyed again once nothing else holds them. */
    public void release(Instant when, UUID by) {
        this.releasedAt = when;
        this.releasedBy = by;
    }
}
