package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedEntity;
import es.crisbr.dentasoft.patients.PatientContactKind;
import es.crisbr.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Someone to reach about a patient ({@code patient_contact}, V016), as FHIR {@code Patient.contact}: a minor's
 * guardian, a relative, who to call in an emergency. A contact never moves to another patient.
 *
 * <p>No {@code toString()}: it would put personal data in logs and error messages.
 */
@Entity
@AuditedEntity(AuditEntityType.PATIENT_CONTACT)
@Table(name = "patient_contact")
public class PatientContact extends TenantScopedEntity {

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 20)
    private PatientContactKind kind;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "phone", length = 20)
    private @Nullable String phone;

    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    protected PatientContact() {}

    public PatientContact(UUID patientId, PatientContactKind kind, String name) {
        this.patientId = patientId;
        this.kind = kind;
        this.name = name;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public PatientContactKind getKind() {
        return kind;
    }

    public void setKind(PatientContactKind kind) {
        this.kind = kind;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public @Nullable String getPhone() {
        return phone;
    }

    public void setPhone(@Nullable String phone) {
        this.phone = phone;
    }

    public @Nullable Instant getDeletedAt() {
        return deletedAt;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    /** Soft-deletes the contact: the row stays. */
    public void markDeleted(Instant when) {
        this.deletedAt = when;
    }
}
