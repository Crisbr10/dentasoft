-- A patient's version never goes back (M04-T05, ADR 0029).
--
-- Runs as dentasoft_owner. V021's trigger checks the version only when deleted_at changes, so an update that first
-- lowered the version could reuse an older row of patient_status_change for a new change of status. Hibernate never
-- lowers a version, but the history of statuses must not depend on it: any update that lowers it is refused, when the
-- transaction commits, like the rest of V021's checks.
--
-- To undo it by hand, as the owner: run V021's CREATE FUNCTION require_patient_status_change() again with
-- CREATE OR REPLACE, then DELETE FROM flyway_schema_history WHERE version = '022';

CREATE OR REPLACE FUNCTION require_patient_status_change()
    RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
BEGIN
    -- A patient is created active: a deactivation is always a change, with its reason.
    IF TG_OP = 'INSERT' THEN
        IF NEW.deleted_at IS NOT NULL THEN
            RAISE EXCEPTION 'patient % was created deactivated', NEW.id
                USING ERRCODE = 'integrity_constraint_violation';
        END IF;
        RETURN NULL;
    END IF;
    IF NEW.version < OLD.version THEN
        RAISE EXCEPTION 'patient % lowered its version', NEW.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.deleted_at IS NOT DISTINCT FROM OLD.deleted_at THEN
        RETURN NULL;
    END IF;
    IF NOT coalesce(NEW.version > OLD.version, false) THEN
        RAISE EXCEPTION 'patient % changed its status without a new version', NEW.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NOT EXISTS (SELECT 1
                   FROM public.patient_status_change c
                   WHERE c.tenant_id = NEW.tenant_id
                     AND c.patient_id = NEW.id
                     AND c.patient_version = NEW.version
                     AND c.action = CASE WHEN NEW.deleted_at IS NULL THEN 'REACTIVATED' ELSE 'DEACTIVATED' END)
    THEN
        RAISE EXCEPTION 'patient % version % has no row in patient_status_change', NEW.id, NEW.version
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END;
$$;
