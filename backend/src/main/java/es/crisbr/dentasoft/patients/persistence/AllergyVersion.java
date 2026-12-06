package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.AllergySeverity;
import es.crisbr.dentasoft.patients.AllergyWithdrawalReason;
import es.crisbr.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A copy of one version of an {@link Allergy} ({@code allergy_version}, V019): the clinical history of changes,
 * withdrawals included with their reason. Only inserted, never changed (the application has no UPDATE on the table):
 * who made the change and when are its {@code createdBy} and {@code createdAt}. Its texts are encrypted with their own
 * columns as context.
 *
 * <p>No setters and no {@code toString()}: it would put health data in logs and error messages.
 */
@Entity
@Table(name = "allergy_version")
public class AllergyVersion extends TenantScopedEntity {

    @Column(name = "allergy_id", nullable = false, updatable = false)
    private UUID allergyId;

    @Column(name = "record_version", nullable = false, updatable = false)
    private long recordVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "change", nullable = false, updatable = false, length = 20)
    private ClinicalChange change;

    @Convert(converter = EncryptedColumns.AllergyVersionSubstance.class)
    @Column(name = "substance", nullable = false, updatable = false)
    private String substance;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, updatable = false, length = 20)
    private AllergySeverity severity;

    @Convert(converter = EncryptedColumns.AllergyVersionNotes.class)
    @Column(name = "notes", updatable = false)
    private @Nullable String notes;

    @Enumerated(EnumType.STRING)
    @Column(name = "withdrawal_reason", updatable = false, length = 30)
    private @Nullable AllergyWithdrawalReason withdrawalReason;

    protected AllergyVersion() {}

    /**
     * A copy of {@code allergy} as it is now, already flushed: its version is the one stored.
     *
     * @param withdrawalReason required for {@link ClinicalChange#WITHDRAWN}, and only for it
     */
    AllergyVersion(Allergy allergy, ClinicalChange change, @Nullable AllergyWithdrawalReason withdrawalReason) {
        Long version = allergy.getVersion();
        if (version == null) {
            throw new IllegalStateException("The allergy must be stored before its copy");
        }
        if ((change == ClinicalChange.WITHDRAWN) != (withdrawalReason != null)) {
            throw new IllegalArgumentException("A withdrawal, and only a withdrawal, has a reason");
        }
        this.allergyId = allergy.getId();
        this.recordVersion = version;
        this.change = change;
        this.substance = allergy.getSubstance();
        this.severity = allergy.getSeverity();
        this.notes = allergy.getNotes();
        this.withdrawalReason = withdrawalReason;
    }

    public UUID getAllergyId() {
        return allergyId;
    }

    public long getRecordVersion() {
        return recordVersion;
    }

    public ClinicalChange getChange() {
        return change;
    }

    public String getSubstance() {
        return substance;
    }

    public AllergySeverity getSeverity() {
        return severity;
    }

    public @Nullable String getNotes() {
        return notes;
    }

    public @Nullable AllergyWithdrawalReason getWithdrawalReason() {
        return withdrawalReason;
    }
}
