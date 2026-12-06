package es.crisbr.dentasoft.patients.persistence;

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
 * A copy of one version of a {@link MedicalHistory} ({@code medical_history_version}, V019): the clinical history of
 * changes. Only inserted, never changed (the application has no UPDATE on the table): who made the change and when are
 * its {@code createdBy} and {@code createdAt}. Its texts are encrypted with their own columns as context.
 *
 * <p>No setters and no {@code toString()}: it would put health data in logs and error messages.
 */
@Entity
@Table(name = "medical_history_version")
public class MedicalHistoryVersion extends TenantScopedEntity {

    @Column(name = "medical_history_id", nullable = false, updatable = false)
    private UUID medicalHistoryId;

    @Column(name = "record_version", nullable = false, updatable = false)
    private long recordVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "change", nullable = false, updatable = false, length = 20)
    private ClinicalChange change;

    @Convert(converter = EncryptedColumns.MedicalHistoryVersionConditions.class)
    @Column(name = "conditions", updatable = false)
    private @Nullable String conditions;

    @Convert(converter = EncryptedColumns.MedicalHistoryVersionMedications.class)
    @Column(name = "medications", updatable = false)
    private @Nullable String medications;

    @Convert(converter = EncryptedColumns.MedicalHistoryVersionNotes.class)
    @Column(name = "notes", updatable = false)
    private @Nullable String notes;

    @Column(name = "no_known_allergies_confirmed_at", updatable = false)
    private @Nullable Instant noKnownAllergiesConfirmedAt;

    @Column(name = "no_known_allergies_confirmed_by", updatable = false)
    private @Nullable UUID noKnownAllergiesConfirmedBy;

    protected MedicalHistoryVersion() {}

    /** A copy of {@code history} as it is now, already flushed: its version is the one stored. */
    MedicalHistoryVersion(MedicalHistory history, ClinicalChange change) {
        Long version = history.getVersion();
        if (version == null) {
            throw new IllegalStateException("The medical history must be stored before its copy");
        }
        this.medicalHistoryId = history.getId();
        this.recordVersion = version;
        this.change = change;
        this.conditions = history.getConditions();
        this.medications = history.getMedications();
        this.notes = history.getNotes();
        this.noKnownAllergiesConfirmedAt = history.getNoKnownAllergiesConfirmedAt();
        this.noKnownAllergiesConfirmedBy = history.getNoKnownAllergiesConfirmedBy();
    }

    public UUID getMedicalHistoryId() {
        return medicalHistoryId;
    }

    public long getRecordVersion() {
        return recordVersion;
    }

    public ClinicalChange getChange() {
        return change;
    }

    public @Nullable String getConditions() {
        return conditions;
    }

    public @Nullable String getMedications() {
        return medications;
    }

    public @Nullable String getNotes() {
        return notes;
    }

    public @Nullable Instant getNoKnownAllergiesConfirmedAt() {
        return noKnownAllergiesConfirmedAt;
    }

    public @Nullable UUID getNoKnownAllergiesConfirmedBy() {
        return noKnownAllergiesConfirmedBy;
    }
}
