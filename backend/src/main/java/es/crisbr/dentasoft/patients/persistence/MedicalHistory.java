package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedEntity;
import es.crisbr.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the clinic knows about a patient's health before treating them ({@code medical_history}, V016): one per
 * patient, and every text encrypted (ADR 0026). It never moves to another patient.
 *
 * <p>No {@code toString()}: it would put health data in logs and error messages.
 */
@Entity
@AuditedEntity(AuditEntityType.MEDICAL_HISTORY)
@Table(name = "medical_history")
public class MedicalHistory extends TenantScopedEntity {

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    /** Past and present conditions («antecedentes»). */
    @Convert(converter = EncryptedColumns.MedicalHistoryConditions.class)
    @Column(name = "conditions")
    private @Nullable String conditions;

    @Convert(converter = EncryptedColumns.MedicalHistoryMedications.class)
    @Column(name = "medications")
    private @Nullable String medications;

    /** Anything else the practitioner should know («observaciones»). */
    @Convert(converter = EncryptedColumns.MedicalHistoryNotes.class)
    @Column(name = "notes")
    private @Nullable String notes;

    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    protected MedicalHistory() {}

    public MedicalHistory(UUID patientId) {
        this.patientId = patientId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public @Nullable String getConditions() {
        return conditions;
    }

    public void setConditions(@Nullable String conditions) {
        this.conditions = conditions;
    }

    public @Nullable String getMedications() {
        return medications;
    }

    public void setMedications(@Nullable String medications) {
        this.medications = medications;
    }

    public @Nullable String getNotes() {
        return notes;
    }

    public void setNotes(@Nullable String notes) {
        this.notes = notes;
    }

    public @Nullable Instant getDeletedAt() {
        return deletedAt;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    /** Soft-deletes the history: the row stays, as clinical data is never deleted. */
    public void markDeleted(Instant when) {
        this.deletedAt = when;
    }
}
