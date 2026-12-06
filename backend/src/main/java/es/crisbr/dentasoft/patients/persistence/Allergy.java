package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedEntity;
import es.crisbr.dentasoft.patients.AllergySeverity;
import es.crisbr.dentasoft.tenancy.TenantScopedEntity;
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
 * An allergy or intolerance of a patient ({@code allergy}, V016), as FHIR {@code AllergyIntolerance}. The substance and
 * the notes are encrypted (ADR 0026); the severity is not, so serious allergies can be found without decrypting
 * anything. It never moves to another patient, and its substance never changes: one recorded by mistake is withdrawn
 * as {@link es.crisbr.dentasoft.patients.AllergyWithdrawalReason#ENTERED_IN_ERROR} and recorded again. Every insert and
 * update has its copy in {@link AllergyVersion} ({@link ClinicalHistoryRecorder}, V019).
 *
 * <p>No {@code toString()}: it would put health data in logs and error messages.
 */
@Entity
@AuditedEntity(AuditEntityType.ALLERGY)
@Table(name = "allergy")
public class Allergy extends TenantScopedEntity {

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Convert(converter = EncryptedColumns.AllergySubstance.class)
    @Column(name = "substance", nullable = false)
    private String substance;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, length = 20)
    private AllergySeverity severity;

    /** The reaction and anything else worth knowing. */
    @Convert(converter = EncryptedColumns.AllergyNotes.class)
    @Column(name = "notes")
    private @Nullable String notes;

    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    protected Allergy() {}

    public Allergy(UUID patientId, String substance, AllergySeverity severity) {
        this.patientId = patientId;
        this.substance = substance;
        this.severity = severity;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public String getSubstance() {
        return substance;
    }

    public AllergySeverity getSeverity() {
        return severity;
    }

    public void setSeverity(AllergySeverity severity) {
        this.severity = severity;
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

    /**
     * Soft-deletes the allergy: the row stays, as clinical data is never deleted. The reason is in its {@link
     * AllergyVersion}.
     */
    public void markDeleted(Instant when) {
        this.deletedAt = when;
    }
}
