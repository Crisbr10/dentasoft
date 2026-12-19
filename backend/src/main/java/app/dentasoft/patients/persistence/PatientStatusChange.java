package app.dentasoft.patients.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.patients.PatientDeactivationReason;
import app.dentasoft.patients.PatientReactivationReason;
import app.dentasoft.patients.PatientStatusAction;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * A deactivation or reactivation of a patient ({@code patient_status_change}, V021, ADR 0029). Only inserted, never
 * changed (the application has no UPDATE on the table): the patient's {@code deleted_at} is the current status, and
 * these rows are its history. Who did it and when are its {@code createdBy} and {@code createdAt}.
 *
 * <p>The database refuses a change of {@code patient.deleted_at} without its row here, for the version it leaves.
 *
 * <p>No setters and no {@code toString()}.
 */
@Entity
@AuditedEntity(AuditEntityType.PATIENT_STATUS_CHANGE)
@Table(name = "patient_status_change")
public class PatientStatusChange extends TenantScopedEntity {

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 20)
    private PatientStatusAction action;

    /** The name of a {@link PatientDeactivationReason} or a {@link PatientReactivationReason}, by {@code action}. */
    @Column(name = "reason", nullable = false, updatable = false, length = 30)
    private String reason;

    @Column(name = "patient_version", nullable = false, updatable = false)
    private long patientVersion;

    protected PatientStatusChange() {}

    private PatientStatusChange(UUID patientId, PatientStatusAction action, String reason, long patientVersion) {
        this.patientId = patientId;
        this.action = action;
        this.reason = reason;
        this.patientVersion = patientVersion;
    }

    /**
     * The patient was deactivated.
     *
     * @param patientVersion the patient's version that the deactivation leaves
     */
    public static PatientStatusChange deactivation(
            UUID patientId, PatientDeactivationReason reason, long patientVersion) {
        return new PatientStatusChange(patientId, PatientStatusAction.DEACTIVATED, reason.name(), patientVersion);
    }

    /**
     * The patient was deactivated when blocked, because their retention period expired (M04-T08). A reason of its own,
     * that nobody chooses: it is not a {@link PatientDeactivationReason}.
     *
     * @param patientVersion the patient's version that the block leaves
     */
    public static PatientStatusChange retentionExpired(UUID patientId, long patientVersion) {
        return new PatientStatusChange(patientId, PatientStatusAction.DEACTIVATED, RETENTION_EXPIRED, patientVersion);
    }

    /** The reason of a deactivation by {@link #retentionExpired}. */
    public static final String RETENTION_EXPIRED = "RETENTION_EXPIRED";

    /**
     * The patient was reactivated.
     *
     * @param patientVersion the patient's version that the reactivation leaves
     */
    public static PatientStatusChange reactivation(
            UUID patientId, PatientReactivationReason reason, long patientVersion) {
        return new PatientStatusChange(patientId, PatientStatusAction.REACTIVATED, reason.name(), patientVersion);
    }

    public UUID getPatientId() {
        return patientId;
    }

    public PatientStatusAction getAction() {
        return action;
    }

    /** The reason's name: of a {@link PatientDeactivationReason} or a {@link PatientReactivationReason}. */
    public String getReason() {
        return reason;
    }

    public long getPatientVersion() {
        return patientVersion;
    }
}
