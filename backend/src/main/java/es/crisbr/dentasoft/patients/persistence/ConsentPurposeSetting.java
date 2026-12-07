package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedEntity;
import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * Whether the clinic offers a consent purpose ({@code consent_purpose_setting}, V024, ADR 0031). A purpose without a
 * row is offered. Turning one off changes no consent: it only stops new grants and makes {@code ContactConsents}
 * answer "no" until it is turned on again.
 */
@Entity
@AuditedEntity(AuditEntityType.CONSENT_PURPOSE)
@Table(name = "consent_purpose_setting")
public class ConsentPurposeSetting extends TenantScopedEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, updatable = false, length = 30)
    private ContactPurpose purpose;

    @Column(name = "offered", nullable = false)
    private boolean offered;

    protected ConsentPurposeSetting() {}

    public ConsentPurposeSetting(ContactPurpose purpose, boolean offered) {
        this.purpose = purpose;
        this.offered = offered;
    }

    public ContactPurpose getPurpose() {
        return purpose;
    }

    public boolean isOffered() {
        return offered;
    }

    public void setOffered(boolean offered) {
        this.offered = offered;
    }
}
