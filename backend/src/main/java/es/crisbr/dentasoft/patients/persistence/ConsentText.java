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
 * One version of the clinic's legal text for a consent purpose, in one language ({@code consent_text}, V020, ADR
 * 0028). Only inserted, never changed (the application has no UPDATE on the table): a correction is a new version.
 * Its date is {@code createdAt}. A grant records which version the patient accepted.
 */
@Entity
@AuditedEntity(AuditEntityType.CONSENT_TEXT)
@Table(name = "consent_text")
public class ConsentText extends TenantScopedEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, updatable = false, length = 30)
    private ContactPurpose purpose;

    @Column(name = "language", nullable = false, updatable = false, length = 2)
    private String language;

    @Column(name = "text_version", nullable = false, updatable = false)
    private int textVersion;

    @Column(name = "body", nullable = false, updatable = false)
    private String body;

    protected ConsentText() {}

    /**
     * @param language ISO 639-1 code, lower case
     * @param textVersion the next number of the clinic's texts of {@code purpose} in {@code language}
     */
    public ConsentText(ContactPurpose purpose, String language, int textVersion, String body) {
        this.purpose = purpose;
        this.language = language;
        this.textVersion = textVersion;
        this.body = body;
    }

    public ContactPurpose getPurpose() {
        return purpose;
    }

    public String getLanguage() {
        return language;
    }

    public int getTextVersion() {
        return textVersion;
    }

    public String getBody() {
        return body;
    }
}
