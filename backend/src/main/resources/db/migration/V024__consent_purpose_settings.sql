-- The consent purposes a clinic offers (M04-T07, ADR 0031).
--
-- Runs as dentasoft_owner. A clinic chooses which of the closed list of purposes (ContactPurpose, ADR 0028) it offers;
-- it never creates new ones. A purpose without a row is offered, so the clinics that existed before this migration
-- keep offering every purpose and need no data.
--
-- Turning a purpose off changes no consent: consent_record stays as it is. While it is off, no consent is granted for
-- it and ContactConsents answers "no" (PURPOSE_DISABLED) even if the last record is a grant; revoking is still allowed.
-- Turning it on again lets each patient's last record decide again.
--
-- The rows are edited (offered changes), so the application keeps UPDATE; they are never deleted (no DELETE by V001's
-- default privileges). Every change is written to audit_log by the entity (@AuditedEntity).
--
-- To undo it by hand, as the owner, in one transaction (every purpose is then offered again):
--   DROP TABLE consent_purpose_setting;
--   DELETE FROM flyway_schema_history WHERE version = '024';

CREATE TABLE consent_purpose_setting
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL REFERENCES clinic (id),
    purpose    varchar(30) NOT NULL,
    offered    boolean     NOT NULL,
    created_at timestamptz NOT NULL,
    created_by uuid,
    updated_at timestamptz NOT NULL,
    updated_by uuid,
    version    bigint      NOT NULL DEFAULT 0,
    CONSTRAINT consent_purpose_setting_purpose_check
        CHECK (purpose IN ('APPOINTMENT_REMINDERS', 'SERVICE_NOTICES', 'MARKETING')),
    -- One row per clinic and purpose; also the index that starts with tenant_id.
    CONSTRAINT consent_purpose_setting_tenant_id_purpose_key UNIQUE (tenant_id, purpose)
);

SELECT enable_tenant_isolation('consent_purpose_setting');
