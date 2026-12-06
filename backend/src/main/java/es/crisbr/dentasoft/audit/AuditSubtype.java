package es.crisbr.dentasoft.audit;

/** What an action meant, when its {@link AuditAction} alone does not say it (FHIR {@code AuditEvent.subtype}). */
public enum AuditSubtype {
    CLINIC_SUSPENDED,
    CLINIC_REACTIVATED,
    /** The platform corrected the clinic's legal name or tax identifier (M01-T11); the values are not recorded. */
    CLINIC_FISCAL_DATA_CORRECTED,
    /** The platform invited the clinic's first administrator (M02-T11), or the same person again after cancelling. */
    FIRST_ADMIN_INVITED,
    /** The platform sent the first administrator's invitation email again; the membership does not change. */
    FIRST_ADMIN_INVITATION_RESENT,
    /** The platform cancelled the first administrator's pending invitation. */
    FIRST_ADMIN_INVITATION_CANCELLED,
    /**
     * A clinic administrator changed the roles of a membership, or invited the same person again with other roles
     * (M02-T13): {@code before} and {@code after} hold the two sets of roles. Written by the database
     * ({@code clinic_membership_roles_audit}, V018), never by the application.
     */
    CLINIC_MEMBERSHIP_ROLES_CHANGED,
    /**
     * The clinic changed its retention period (M04-T05, ADR 0029): {@code before} and {@code after} hold the years,
     * or null when the clinic had or has none and the platform's minimum applies. Written by the database ({@code
     * clinic_settings_retention_audit}, V023), never by the application.
     */
    CLINIC_RETENTION_CHANGED
}
