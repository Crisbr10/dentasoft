package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedEntity;
import es.crisbr.dentasoft.patients.ConsentAction;
import es.crisbr.dentasoft.patients.ConsentMethod;
import es.crisbr.dentasoft.patients.ContactChannel;
import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.patients.PatientContactKind;
import es.crisbr.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A grant or a revocation of a patient's consent to be contacted for one purpose on one channel ({@code
 * consent_record}, V020, ADR 0028). Only inserted, never changed (the application has no UPDATE on the table): the
 * last record of a patient, purpose and channel, by {@code sequenceNumber}, is the current state, and the previous ones
 * are the history. Who recorded it and when are its {@code createdBy} and {@code createdAt}.
 *
 * <p>No setters and no {@code toString()}.
 */
@Entity
@AuditedEntity(AuditEntityType.CONSENT_RECORD)
@Table(name = "consent_record")
public class ConsentRecord extends TenantScopedEntity {

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, updatable = false, length = 30)
    private ContactPurpose purpose;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, updatable = false, length = 20)
    private ContactChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 20)
    private ConsentAction action;

    @Enumerated(EnumType.STRING)
    @Column(name = "obtained_via", nullable = false, updatable = false, length = 20)
    private ConsentMethod obtainedVia;

    @Column(name = "consent_text_id", updatable = false)
    private @Nullable UUID consentTextId;

    @Column(name = "representative_contact_id", updatable = false)
    private @Nullable UUID representativeContactId;

    /** Always {@link PatientContactKind#GUARDIAN} with a representative: part of its composite foreign key. */
    @Enumerated(EnumType.STRING)
    @Column(name = "representative_kind", updatable = false, length = 20)
    private @Nullable PatientContactKind representativeKind;

    @Column(name = "evidence_document_id", updatable = false)
    private @Nullable UUID evidenceDocumentId;

    /** Assigned by the database on insert; {@code null} in a record not read back from it. */
    @Column(name = "sequence_number", insertable = false, updatable = false)
    private @Nullable Long sequenceNumber;

    protected ConsentRecord() {}

    private ConsentRecord(
            UUID patientId,
            ContactPurpose purpose,
            ContactChannel channel,
            ConsentAction action,
            ConsentMethod obtainedVia,
            @Nullable UUID consentTextId,
            @Nullable UUID representativeContactId,
            @Nullable UUID evidenceDocumentId) {
        this.patientId = patientId;
        this.purpose = purpose;
        this.channel = channel;
        this.action = action;
        this.obtainedVia = obtainedVia;
        this.consentTextId = consentTextId;
        this.representativeContactId = representativeContactId;
        this.representativeKind = representativeContactId == null ? null : PatientContactKind.GUARDIAN;
        this.evidenceDocumentId = evidenceDocumentId;
    }

    /**
     * The patient agrees to be contacted for {@code purpose} on {@code channel}.
     *
     * @param consentTextId the version of the legal text they accepted, of the same purpose
     * @param representativeContactId the guardian who consents on their behalf, if any
     */
    public static ConsentRecord grant(
            UUID patientId,
            ContactPurpose purpose,
            ContactChannel channel,
            ConsentMethod obtainedVia,
            UUID consentTextId,
            @Nullable UUID representativeContactId,
            @Nullable UUID evidenceDocumentId) {
        return new ConsentRecord(
                patientId,
                purpose,
                channel,
                ConsentAction.GRANTED,
                obtainedVia,
                consentTextId,
                representativeContactId,
                evidenceDocumentId);
    }

    /** The patient withdraws, or refuses, their consent to be contacted for {@code purpose} on {@code channel}. */
    public static ConsentRecord revocation(
            UUID patientId,
            ContactPurpose purpose,
            ContactChannel channel,
            ConsentMethod obtainedVia,
            @Nullable UUID representativeContactId,
            @Nullable UUID evidenceDocumentId) {
        return new ConsentRecord(
                patientId,
                purpose,
                channel,
                ConsentAction.REVOKED,
                obtainedVia,
                null,
                representativeContactId,
                evidenceDocumentId);
    }

    public UUID getPatientId() {
        return patientId;
    }

    public ContactPurpose getPurpose() {
        return purpose;
    }

    public ContactChannel getChannel() {
        return channel;
    }

    public ConsentAction getAction() {
        return action;
    }

    public ConsentMethod getObtainedVia() {
        return obtainedVia;
    }

    public @Nullable UUID getConsentTextId() {
        return consentTextId;
    }

    public @Nullable UUID getRepresentativeContactId() {
        return representativeContactId;
    }

    public @Nullable UUID getEvidenceDocumentId() {
        return evidenceDocumentId;
    }

    public @Nullable Long getSequenceNumber() {
        return sequenceNumber;
    }
}
