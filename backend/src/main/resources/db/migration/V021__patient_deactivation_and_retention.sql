-- Deactivation and reactivation of patients, and the clinic's retention period (M04-T05, ADR 0029).
--
-- Runs as dentasoft_owner. A patient is never deleted: patient.deleted_at (V016) marks a deactivated patient, and
-- every deactivation and reactivation adds a row to patient_status_change, with its reason from a closed list, who did
-- it (created_by) and when (created_at). The application can only insert into it and read it (no UPDATE, and no
-- DELETE by V001's default privileges), so the history of a patient's status is never lost.
--
-- No change of status goes without its row: a deferred constraint trigger on patient checks, when the transaction
-- commits, that an update that changes deleted_at also raised the patient's version, and that the version it leaves has
-- its row in patient_status_change with the matching action. As in V019, the check reads under the clinic's Row Level
-- Security, at commit, in the same transaction.
--
-- Deactivating a patient changes nothing else: contacts, medical history, allergies and consents stay as they are, so
-- a reactivation gives the patient back exactly as they were.
--
-- clinic_settings.retention_years is how long the clinic keeps a patient's records after the last care (ADR 0029).
-- NULL means the platform's minimum (dentasoft.patients.retention.minimum-years). The state law (Ley 41/2002, art. 17)
-- asks for at least 5 years, and some regions ask for more, so a clinic can raise it but never set it below 5.
--
-- To undo it by hand, as the owner, in one transaction (the history of statuses is lost: export it first if it
-- matters):
--   DROP TRIGGER patient_status_change_required ON patient; DROP FUNCTION require_patient_status_change();
--   DROP TABLE patient_status_change;
--   ALTER TABLE clinic_settings DROP COLUMN retention_years;
--   DELETE FROM flyway_schema_history WHERE version = '021';

CREATE TABLE patient_status_change
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid        NOT NULL REFERENCES clinic (id),
    patient_id     uuid        NOT NULL,
    action         varchar(20) NOT NULL,
    reason         varchar(30) NOT NULL,
    -- The patient's version that this change left: what the trigger below looks for.
    patient_version bigint     NOT NULL,
    created_at     timestamptz NOT NULL,
    created_by     uuid,
    updated_at     timestamptz NOT NULL,
    updated_by     uuid,
    version        bigint      NOT NULL DEFAULT 0,
    CONSTRAINT patient_status_change_action_check CHECK (action IN ('DEACTIVATED', 'REACTIVATED')),
    -- Each action has its own closed list of reasons.
    CONSTRAINT patient_status_change_reason_check CHECK (
        (action = 'DEACTIVATED' AND reason IN ('DUPLICATE', 'ENTERED_IN_ERROR', 'TRANSFERRED', 'DECEASED',
                                               'PATIENT_REQUEST', 'NO_LONGER_ATTENDING'))
            OR (action = 'REACTIVATED' AND reason IN ('DEACTIVATED_IN_ERROR', 'PATIENT_RETURNED'))),
    CONSTRAINT patient_status_change_patient_version_check CHECK (patient_version >= 0),
    CONSTRAINT patient_status_change_patient_fkey FOREIGN KEY (tenant_id, patient_id) REFERENCES patient (tenant_id, id),
    -- One change per version of the patient. Also the index that starts with tenant_id.
    CONSTRAINT patient_status_change_tenant_id_patient_id_patient_version_key
        UNIQUE (tenant_id, patient_id, patient_version)
);

-- Insert and read only: a change of status is never edited.
REVOKE UPDATE ON patient_status_change FROM dentasoft_app;

SELECT enable_tenant_isolation('patient_status_change');

-- A patient is inserted active, and an update that changes deleted_at must raise the version and leave its row in patient_status_change:
-- DEACTIVATED when it sets deleted_at, REACTIVATED when it clears it.
CREATE FUNCTION require_patient_status_change()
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

CREATE CONSTRAINT TRIGGER patient_status_change_required
    AFTER INSERT OR UPDATE
    ON patient
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
EXECUTE FUNCTION require_patient_status_change();

ALTER TABLE clinic_settings
    ADD COLUMN retention_years smallint,
    ADD CONSTRAINT clinic_settings_retention_years_check CHECK (retention_years BETWEEN 5 AND 100);
