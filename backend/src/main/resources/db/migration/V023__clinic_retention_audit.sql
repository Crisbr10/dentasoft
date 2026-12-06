-- Every change of a clinic's retention period is recorded with the period before and after (M04-T05, ADR 0029).
--
-- Runs as dentasoft_owner. As V018 does for a membership's roles: the trigger clinic_settings_retention_audit writes
-- the entry in audit_log itself, taking both periods from the row, never from a parameter, because the application
-- cannot write audit_log.details (V004). The application writes no entry of its own for that update
-- (@RecordedByDatabase on ClinicSettings.retentionYears, AuditChangeListener), so there is one entry per change.
-- Saving the other settings, which never changes the period, keeps its ordinary entry from the application.
--
-- before and after are numbers of years, or null when the clinic had or has none and the platform's minimum applies.
-- Numbers and nulls satisfy audit_log_details_codes_check (V018), which only restricts strings and keys.
--
-- To undo it by hand, as the owner: DROP TRIGGER clinic_settings_retention_audit ON clinic_settings;
-- DROP FUNCTION audit_clinic_settings_retention(); remove @RecordedByDatabase from ClinicSettings.retentionYears first,
-- or its changes go unrecorded; the entries already written stay. Then DELETE FROM flyway_schema_history WHERE
-- version = '023';

-- A change of the clinic's retention period by the application, recorded by the database: the clinic and both periods
-- come from the row, the user from app.user_id (TenantAwareJpaDialect). A change without a user is refused rather than
-- left unrecorded. SECURITY DEFINER, as the owner, because the application may not write details; the owner is subject
-- to Row Level Security too, so the entry is only written under the transaction's clinic, which is the row's.
CREATE FUNCTION audit_clinic_settings_retention()
    RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = pg_catalog, pg_temp
AS
$$
DECLARE
    v_actor uuid := NULLIF(current_setting('app.user_id', true), '')::uuid;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'the retention period of a clinic is changed by a user (app.user_id)'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    INSERT INTO public.audit_log (id, tenant_id, actor_type, actor_id, action, entity_type, entity_id, outcome,
                                  details)
    VALUES (uuidv7(), NEW.tenant_id, 'USER', v_actor, 'UPDATE', 'CLINIC_SETTINGS', NEW.id, 'SUCCESS',
            jsonb_build_object('subtype', 'CLINIC_RETENTION_CHANGED',
                               'before', OLD.retention_years,
                               'after', NEW.retention_years));
    RETURN NULL;
END;
$$;
ALTER FUNCTION audit_clinic_settings_retention() OWNER TO dentasoft_owner;
-- V001 already keeps new functions from PUBLIC; said again because this one runs as the owner. A trigger needs no
-- EXECUTE from whoever fires it.
REVOKE EXECUTE ON FUNCTION audit_clinic_settings_retention() FROM PUBLIC;

CREATE TRIGGER clinic_settings_retention_audit
    AFTER UPDATE OF retention_years
    ON clinic_settings
    FOR EACH ROW
    WHEN (OLD.retention_years IS DISTINCT FROM NEW.retention_years AND current_user = 'dentasoft_app')
EXECUTE FUNCTION audit_clinic_settings_retention();
