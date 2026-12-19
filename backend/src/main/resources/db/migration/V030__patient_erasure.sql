-- Erasure of a patient whose retention period has expired, in two phases (M04-T08, ADR 0039).
--
-- Runs as dentasoft_owner. Once a patient's retention period has expired (eligibleFrom, ADR 0029) and an ADMIN_CLINICA
-- confirms it, the patient is blocked (art. 32 LOPDGDD): patient.blocked_at is set, the patient is deactivated in the
-- same transaction and the clinic no longer sees them anywhere. After the clinic's blocking period, an ADMIN_CLINICA
-- confirms the destruction and destroy_patient deletes every row of the patient. What stays is patient_erasure, a record
-- without personal data, and the entries of audit_log (identifiers only, ADR 0012).
--
-- 1. patient.blocked_at: when the patient was blocked. A blocked patient is deactivated and never changes again (the
--    trigger patient_blocked_guard), and a patient is only blocked with its row in patient_erasure.
-- 2. patient_legal_hold: a claim, judicial proceeding or authority request about a patient. While one is active (not
--    released) the patient is neither blocked nor destroyed. The note is mandatory and encrypted (ADR 0026).
-- 3. patient_erasure: one row per blocked patient, with identifiers, dates, who confirmed each phase and the legal
--    basis. It has no foreign key to patient, so it outlives the patient. The application inserts it and reads it; only
--    destroy_patient marks it destroyed (and, after a restore, the owner's reapply_patient_destruction).
-- 4. clinic_settings.erasure_blocking_months: how long a blocked patient is kept before it can be destroyed. NULL, the
--    default, means the clinic has not set it and nothing can be destroyed: the period is for the clinic's lawyer.
--    Every change is recorded by the database, as V023 does for the retention period.
-- 5. destroy_patient(patient): deletes the patient's rows, as the owner, only under the transaction's clinic (the owner
--    is subject to Row Level Security too), only for a blocked patient whose blocking period has ended and who has no
--    active legal hold, and writes its audit entry. The application has no DELETE on any of these tables: this
--    function is its only way to delete them, so the insert-only tables (versions, consents, statuses) stay insert-only.
--    The deletions themselves are one function, delete_patient_rows, that only the owner runs.
--    record_blocked_patient_export(patient, reason) records why a blocked patient was exported (legal export).
-- 6. reapply_patient_destruction(clinic, erasure, patient, record): after a backup is restored, destroys again the
--    patient a destruction record of the object storage names (infra/staging/reaplicar-destrucciones.sh), if its dates
--    are those of a real destruction and the patient has no active legal hold. Only the owner runs it, never the
--    application.
-- 7. The platform's minimum retention becomes 15 years (application.yml). A clinic with fewer stored years is raised to
--    15 here, and each change is recorded in audit_log by the system.
--
-- To undo it by hand, as the owner, in one transaction (a destroyed patient cannot be given back):
--   DROP FUNCTION reapply_patient_destruction(uuid, uuid, uuid, jsonb); DROP FUNCTION destroy_patient(uuid);
--   DROP FUNCTION delete_patient_rows(uuid, uuid); DROP FUNCTION record_blocked_patient_export(uuid, text);
--   (after require_expired_retention) DROP FUNCTION patient_last_care(uuid, uuid);
--   DROP TRIGGER clinic_settings_erasure_blocking_audit ON clinic_settings; DROP FUNCTION
--   audit_clinic_settings_erasure_blocking(); ALTER TABLE clinic_settings DROP COLUMN erasure_blocking_months;
--   DROP TRIGGER patient_blocked_guard ON patient; DROP FUNCTION guard_blocked_patient();
--   DROP TRIGGER patient_erasure_not_early ON patient_erasure; DROP FUNCTION require_expired_retention();
--   DROP FUNCTION patient_is_blocked(uuid, uuid) (remove the restrictions of Appointment and Document first);
--   DROP TABLE patient_erasure; DROP TABLE patient_legal_hold;
--   restore patient_status_change_reason_check without RETENTION_EXPIRED (no row may use it), and V017's GRANT UPDATE
--   on patient; ALTER TABLE patient DROP COLUMN blocked_at;
--   the retention periods raised to 15 stay raised (audit_log says which ones and from what);
--   DELETE FROM flyway_schema_history WHERE version = '030'.

-- 1. Blocked patients.

ALTER TABLE patient
    ADD COLUMN blocked_at timestamptz,
    -- A blocked patient is always deactivated.
    ADD CONSTRAINT patient_blocked_deactivated_check CHECK (blocked_at IS NULL OR deleted_at IS NOT NULL);

REVOKE UPDATE ON patient FROM dentasoft_app;
GRANT UPDATE (tenant_id, given_name, family_name, name_search, birth_date, sex, national_id, national_id_hash, phone,
              phone_search, email, address_line, postal_code, city, province, country_code, preferred_language,
              deleted_at, blocked_at, updated_at, updated_by, version) ON patient TO dentasoft_app;

-- Blocking deactivates the patient with its own reason.
ALTER TABLE patient_status_change
    DROP CONSTRAINT patient_status_change_reason_check,
    ADD CONSTRAINT patient_status_change_reason_check CHECK (
        (action = 'DEACTIVATED' AND reason IN ('DUPLICATE', 'ENTERED_IN_ERROR', 'TRANSFERRED', 'DECEASED',
                                               'PATIENT_REQUEST', 'NO_LONGER_ATTENDING', 'RETENTION_EXPIRED'))
            OR (action = 'REACTIVATED' AND reason IN ('DEACTIVATED_IN_ERROR', 'PATIENT_RETURNED')));

-- 2. Legal holds.

CREATE TABLE patient_legal_hold
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid        NOT NULL REFERENCES clinic (id),
    patient_id  uuid        NOT NULL,
    reason      varchar(30) NOT NULL,
    -- Mandatory, and about the patient: encrypted by the application (ADR 0026).
    note        text        NOT NULL,
    released_at timestamptz,
    released_by uuid,
    created_at  timestamptz NOT NULL,
    created_by  uuid,
    updated_at  timestamptz NOT NULL,
    updated_by  uuid,
    version     bigint      NOT NULL DEFAULT 0,
    CONSTRAINT patient_legal_hold_reason_check
        CHECK (reason IN ('CLAIM', 'JUDICIAL_PROCEEDING', 'AUTHORITY_REQUEST')),
    CONSTRAINT patient_legal_hold_note_encrypted_check CHECK (note ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT patient_legal_hold_released_check CHECK ((released_at IS NULL) = (released_by IS NULL)),
    CONSTRAINT patient_legal_hold_patient_fkey FOREIGN KEY (tenant_id, patient_id) REFERENCES patient (tenant_id, id)
);

CREATE INDEX patient_legal_hold_tenant_id_patient_id_idx ON patient_legal_hold (tenant_id, patient_id);

-- A hold is placed and released, never edited (no DELETE, by V001's default privileges).
REVOKE UPDATE ON patient_legal_hold FROM dentasoft_app;
GRANT UPDATE (released_at, released_by, updated_at, updated_by, version) ON patient_legal_hold TO dentasoft_app;

SELECT enable_tenant_isolation('patient_legal_hold');

-- 3. The erasure record.

CREATE TABLE patient_erasure
(
    id                      uuid PRIMARY KEY,
    tenant_id               uuid        NOT NULL REFERENCES clinic (id),
    -- No foreign key: the record outlives the patient.
    patient_id              uuid        NOT NULL,
    legal_basis             varchar(30) NOT NULL,
    -- The retention that expired: the date of the last care, the years applied and the day the period ended.
    last_care_date          date        NOT NULL,
    retention_years         smallint    NOT NULL,
    eligible_from           date        NOT NULL,
    blocked_at              timestamptz NOT NULL,
    blocked_by              uuid        NOT NULL,
    -- Written by destroy_patient only.
    blocking_months         smallint,
    destroyed_at            timestamptz,
    destroyed_by            uuid,
    created_at              timestamptz NOT NULL,
    created_by              uuid,
    updated_at              timestamptz NOT NULL,
    updated_by              uuid,
    version                 bigint      NOT NULL DEFAULT 0,
    CONSTRAINT patient_erasure_legal_basis_check CHECK (legal_basis IN ('RETENTION_EXPIRED')),
    -- At least the 15 years of the whole record (ADR 0039): a shorter period configured in the application is refused
    -- here rather than applied.
    CONSTRAINT patient_erasure_retention_years_check CHECK (retention_years BETWEEN 15 AND 100),
    CONSTRAINT patient_erasure_eligible_from_check CHECK (eligible_from > last_care_date),
    CONSTRAINT patient_erasure_destroyed_check CHECK (
        (destroyed_at IS NULL AND destroyed_by IS NULL AND blocking_months IS NULL)
            OR (destroyed_at IS NOT NULL AND destroyed_by IS NOT NULL AND blocking_months IS NOT NULL
            AND destroyed_at >= blocked_at)),
    -- One record per patient. Also the index that starts with tenant_id.
    CONSTRAINT patient_erasure_tenant_id_patient_id_key UNIQUE (tenant_id, patient_id)
);

-- Insert and read only: destroy_patient, as the owner, completes it (and so does reapply_patient_destruction, below).
REVOKE UPDATE ON patient_erasure FROM dentasoft_app;

SELECT enable_tenant_isolation('patient_erasure');

-- The last care of a patient who is not blocked: admission, the last change of their clinical records, or their last
-- appointment that took place. NULL for a patient the clinic does not have, or has blocked. The block checks the
-- record against it, and so does reapply_patient_destruction when the restored copy has no block.
CREATE FUNCTION patient_last_care(p_tenant_id uuid, p_patient_id uuid)
    RETURNS timestamptz
    LANGUAGE sql
    STABLE
    SET search_path = pg_catalog, pg_temp
AS
$$
SELECT greatest(p.created_at,
                (SELECT max(v.created_at)
                 FROM public.medical_history_version v
                          JOIN public.medical_history m ON m.tenant_id = v.tenant_id AND m.id = v.medical_history_id
                 WHERE m.tenant_id = p.tenant_id AND m.patient_id = p.id),
                (SELECT max(v.created_at)
                 FROM public.allergy_version v
                          JOIN public.allergy a ON a.tenant_id = v.tenant_id AND a.id = v.allergy_id
                 WHERE a.tenant_id = p.tenant_id AND a.patient_id = p.id),
                (SELECT max(a.starts_at)
                 FROM public.appointment a
                 WHERE a.tenant_id = p.tenant_id AND a.patient_id = p.id
                   AND a.status IN ('IN_PROGRESS', 'FULFILLED')))
FROM public.patient p
WHERE p.tenant_id = p_tenant_id AND p.id = p_patient_id AND p.blocked_at IS NULL
$$;
ALTER FUNCTION patient_last_care(uuid, uuid) OWNER TO dentasoft_owner;
REVOKE EXECUTE ON FUNCTION patient_last_care(uuid, uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION patient_last_care(uuid, uuid) TO dentasoft_app;

-- Nothing is blocked before its retention period expires, and the database does not take the application's word for
-- it: it works out the patient's last care again (the same sources as PatientRetentions: admission, last change of the
-- medical history or allergies, last attended appointment), as a day in the clinic's time zone, and refuses a record
-- whose dates do not match it, whose period is shorter than the clinic's or than 15 years, or that is not yet due.
-- When and by whom are the transaction's: now() and app.user_id, whatever the application sent. A row for another
-- clinic than the active one is left to Row Level Security, which refuses it after this trigger.
CREATE FUNCTION require_expired_retention()
    RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
DECLARE
    v_actor     uuid := NULLIF(current_setting('app.user_id', true), '')::uuid;
    v_zone      text;
    v_clinic    smallint;
    v_last_care timestamptz;
BEGIN
    IF NEW.tenant_id IS DISTINCT FROM NULLIF(current_setting('app.tenant_id', true), '')::uuid THEN
        RETURN NEW;
    END IF;
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'a patient is blocked by a user (app.user_id)'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    NEW.blocked_at := now();
    NEW.blocked_by := v_actor;
    -- A block, never a destruction: only destroy_patient completes the record.
    NEW.destroyed_at := NULL;
    NEW.destroyed_by := NULL;
    NEW.blocking_months := NULL;

    SELECT c.timezone INTO v_zone FROM public.clinic c WHERE c.id = NEW.tenant_id;
    SELECT s.retention_years INTO v_clinic FROM public.clinic_settings s WHERE s.tenant_id = NEW.tenant_id;
    v_last_care := public.patient_last_care(NEW.tenant_id, NEW.patient_id);

    IF v_zone IS NULL OR v_last_care IS NULL THEN
        RAISE EXCEPTION 'patient % is not an unblocked patient of the active clinic', NEW.patient_id
            USING ERRCODE = 'no_data_found';
    END IF;
    IF NEW.last_care_date <> (v_last_care AT TIME ZONE v_zone)::date
        OR NEW.retention_years < greatest(coalesce(v_clinic, 15), 15)
        OR NEW.eligible_from <> (NEW.last_care_date + make_interval(years => NEW.retention_years))::date
        OR NEW.eligible_from > (NEW.blocked_at AT TIME ZONE v_zone)::date
    THEN
        RAISE EXCEPTION 'patient % is blocked before its retention period expires', NEW.patient_id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- Only for the application, which blocks patients, and for any record that is not yet destroyed. The one record the
-- check lets through is one that is already destroyed and not the application's: reapply_patient_destruction stores,
-- as the owner, the destruction a restored copy lost, with the dates it had when it happened.
CREATE TRIGGER patient_erasure_not_early
    BEFORE INSERT
    ON patient_erasure
    FOR EACH ROW
    WHEN (current_user = 'dentasoft_app' OR NEW.destroyed_at IS NULL)
EXECUTE FUNCTION require_expired_retention();

-- A patient is blocked once, in the transaction that wrote its record in patient_erasure and at the record's time, and
-- a blocked patient never changes: not reactivated, not unblocked, not edited. Only destroy_patient deletes it.
CREATE FUNCTION guard_blocked_patient()
    RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
BEGIN
    IF OLD.blocked_at IS NOT NULL THEN
        RAISE EXCEPTION 'patient % is blocked and cannot change', OLD.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NOT EXISTS (SELECT 1
                   FROM public.patient_erasure e
                   WHERE e.tenant_id = NEW.tenant_id
                     AND e.patient_id = NEW.id
                     AND e.blocked_at = now())
    THEN
        RAISE EXCEPTION 'patient % is blocked without its row in patient_erasure', NEW.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF EXISTS (SELECT 1
               FROM public.patient_legal_hold h
               WHERE h.tenant_id = NEW.tenant_id
                 AND h.patient_id = NEW.id
                 AND h.released_at IS NULL)
    THEN
        RAISE EXCEPTION 'patient % has an active legal hold', NEW.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    NEW.blocked_at := now();
    RETURN NEW;
END;
$$;

CREATE TRIGGER patient_blocked_guard
    BEFORE UPDATE
    ON patient
    FOR EACH ROW
    WHEN (OLD.blocked_at IS NOT NULL OR NEW.blocked_at IS NOT NULL)
EXECUTE FUNCTION guard_blocked_patient();

-- Whether a patient of the clinic is blocked: the Hibernate restriction of the entities that hang from a patient in
-- other modules (Appointment, Document) calls it, so their rows disappear with the patient. SECURITY INVOKER, under the
-- clinic's Row Level Security. One lookup of the patient's unique key per row.
CREATE FUNCTION patient_is_blocked(p_tenant_id uuid, p_patient_id uuid)
    RETURNS boolean
    LANGUAGE sql
    STABLE
    SET search_path = pg_catalog, pg_temp
AS
$$
SELECT EXISTS (SELECT 1
               FROM public.patient p
               WHERE p.tenant_id = p_tenant_id AND p.id = p_patient_id AND p.blocked_at IS NOT NULL)
$$;
REVOKE EXECUTE ON FUNCTION patient_is_blocked(uuid, uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION patient_is_blocked(uuid, uuid) TO dentasoft_app;

-- 4. The clinic's blocking period.

ALTER TABLE clinic_settings
    ADD COLUMN erasure_blocking_months smallint,
    ADD CONSTRAINT clinic_settings_erasure_blocking_months_check CHECK (erasure_blocking_months BETWEEN 1 AND 1200);

-- As audit_clinic_settings_retention (V023): the database records every change, with the period before and after.
CREATE FUNCTION audit_clinic_settings_erasure_blocking()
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
        RAISE EXCEPTION 'the blocking period of a clinic is changed by a user (app.user_id)'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    INSERT INTO public.audit_log (id, tenant_id, actor_type, actor_id, action, entity_type, entity_id, outcome,
                                  details)
    VALUES (uuidv7(), NEW.tenant_id, 'USER', v_actor, 'UPDATE', 'CLINIC_SETTINGS', NEW.id, 'SUCCESS',
            jsonb_build_object('subtype', 'CLINIC_ERASURE_BLOCKING_CHANGED',
                               'before', OLD.erasure_blocking_months,
                               'after', NEW.erasure_blocking_months));
    RETURN NULL;
END;
$$;
ALTER FUNCTION audit_clinic_settings_erasure_blocking() OWNER TO dentasoft_owner;
REVOKE EXECUTE ON FUNCTION audit_clinic_settings_erasure_blocking() FROM PUBLIC;

CREATE TRIGGER clinic_settings_erasure_blocking_audit
    AFTER UPDATE OF erasure_blocking_months
    ON clinic_settings
    FOR EACH ROW
    WHEN (OLD.erasure_blocking_months IS DISTINCT FROM NEW.erasure_blocking_months
        AND current_user = 'dentasoft_app')
EXECUTE FUNCTION audit_clinic_settings_erasure_blocking();

-- 5. Destruction.
--
-- delete_patient_rows holds every deletion of a patient: destroy_patient and reapply_patient_destruction both call it,
-- so what a destruction deletes is written once. It checks nothing: whoever calls it has already decided. Only the
-- owner runs it (the application has no EXECUTE), and the owner is subject to Row Level Security, so it only reaches
-- the rows of the transaction's clinic whatever clinic it is given.
CREATE FUNCTION delete_patient_rows(p_tenant_id uuid, p_patient_id uuid)
    RETURNS void
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
BEGIN
    -- Children first: no foreign key cascades. PatientDestructionCoverageTests fails if a table with patient_id is
    -- missing here.
    DELETE FROM public.appointment_status_history h
        USING public.appointment a
    WHERE h.tenant_id = p_tenant_id AND a.tenant_id = p_tenant_id AND h.appointment_id = a.id
      AND a.patient_id = p_patient_id;
    DELETE FROM public.appointment a WHERE a.tenant_id = p_tenant_id AND a.patient_id = p_patient_id;
    DELETE FROM public.consent_record c WHERE c.tenant_id = p_tenant_id AND c.patient_id = p_patient_id;
    DELETE FROM public.patient_contact c WHERE c.tenant_id = p_tenant_id AND c.patient_id = p_patient_id;
    DELETE FROM public.medical_history_version v
        USING public.medical_history m
    WHERE v.tenant_id = p_tenant_id AND m.tenant_id = p_tenant_id AND v.medical_history_id = m.id
      AND m.patient_id = p_patient_id;
    DELETE FROM public.medical_history m WHERE m.tenant_id = p_tenant_id AND m.patient_id = p_patient_id;
    DELETE FROM public.allergy_version v
        USING public.allergy a
    WHERE v.tenant_id = p_tenant_id AND a.tenant_id = p_tenant_id AND v.allergy_id = a.id
      AND a.patient_id = p_patient_id;
    DELETE FROM public.allergy a WHERE a.tenant_id = p_tenant_id AND a.patient_id = p_patient_id;
    DELETE FROM public.document d WHERE d.tenant_id = p_tenant_id AND d.patient_id = p_patient_id;
    -- The patient's id is only in the key: {clinic}/patients/{patient}/{object}.
    DELETE FROM public.storage_orphan o
    WHERE o.tenant_id = p_tenant_id
      AND o.storage_key LIKE p_tenant_id::text || '/patients/' || p_patient_id::text || '/%';
    DELETE FROM public.patient_status_change c WHERE c.tenant_id = p_tenant_id AND c.patient_id = p_patient_id;
    DELETE FROM public.patient_legal_hold h WHERE h.tenant_id = p_tenant_id AND h.patient_id = p_patient_id;
    -- The row holds the blind index (national_id_hash) and the search columns too.
    DELETE FROM public.patient p WHERE p.tenant_id = p_tenant_id AND p.id = p_patient_id;
END;
$$;
ALTER FUNCTION delete_patient_rows(uuid, uuid) OWNER TO dentasoft_owner;
REVOKE EXECUTE ON FUNCTION delete_patient_rows(uuid, uuid) FROM PUBLIC;

-- SECURITY DEFINER as the owner, with a fixed search_path and every name qualified. The clinic is the transaction's
-- (app.tenant_id), never a parameter: the owner is subject to Row Level Security (FORCE, NOBYPASSRLS), so a patient of
-- another clinic is not found and nothing of it is touched. The user is the transaction's (app.user_id). Returns
-- nothing: the patient either is destroyed or the call fails and the transaction rolls back.
CREATE FUNCTION destroy_patient(p_patient_id uuid)
    RETURNS void
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = pg_catalog, pg_temp
AS
$$
DECLARE
    v_tenant  uuid := NULLIF(current_setting('app.tenant_id', true), '')::uuid;
    v_actor   uuid := NULLIF(current_setting('app.user_id', true), '')::uuid;
    v_months  smallint;
    v_erasure public.patient_erasure%ROWTYPE;
BEGIN
    IF v_tenant IS NULL OR v_actor IS NULL THEN
        RAISE EXCEPTION 'a patient is destroyed by a user of the active clinic (app.tenant_id, app.user_id)'
            USING ERRCODE = 'insufficient_privilege';
    END IF;

    -- Locks the patient, so two destructions of the same patient do not run together.
    PERFORM 1 FROM public.patient p WHERE p.tenant_id = v_tenant AND p.id = p_patient_id AND p.blocked_at IS NOT NULL
        FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'patient % is not a blocked patient of the active clinic', p_patient_id
            USING ERRCODE = 'no_data_found';
    END IF;

    SELECT * INTO v_erasure
    FROM public.patient_erasure e
    WHERE e.tenant_id = v_tenant AND e.patient_id = p_patient_id AND e.destroyed_at IS NULL;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'patient % has no open erasure record', p_patient_id
            USING ERRCODE = 'no_data_found';
    END IF;

    SELECT s.erasure_blocking_months INTO v_months FROM public.clinic_settings s WHERE s.tenant_id = v_tenant;
    IF v_months IS NULL THEN
        RAISE EXCEPTION 'the clinic has no blocking period: nothing can be destroyed'
            USING ERRCODE = 'object_not_in_prerequisite_state';
    END IF;
    IF v_erasure.blocked_at + make_interval(months => v_months) > now() THEN
        RAISE EXCEPTION 'the blocking period of patient % has not ended', p_patient_id
            USING ERRCODE = 'object_not_in_prerequisite_state';
    END IF;
    IF EXISTS (SELECT 1
               FROM public.patient_legal_hold h
               WHERE h.tenant_id = v_tenant AND h.patient_id = p_patient_id AND h.released_at IS NULL) THEN
        RAISE EXCEPTION 'patient % has an active legal hold', p_patient_id
            USING ERRCODE = 'object_not_in_prerequisite_state';
    END IF;

    -- Every row of the patient but its record (delete_patient_rows).
    PERFORM public.delete_patient_rows(v_tenant, p_patient_id);

    UPDATE public.patient_erasure e
    SET blocking_months = v_months,
        destroyed_at    = now(),
        destroyed_by    = v_actor,
        updated_at      = now(),
        updated_by      = v_actor,
        version         = e.version + 1
    WHERE e.id = v_erasure.id;

    INSERT INTO public.audit_log (id, tenant_id, actor_type, actor_id, action, entity_type, entity_id, outcome,
                                  details)
    VALUES (uuidv7(), v_tenant, 'USER', v_actor, 'DELETE', 'PATIENT', p_patient_id, 'SUCCESS',
            jsonb_build_object('subtype', 'PATIENT_DESTROYED', 'erasure', v_erasure.id::text,
                               'legalBasis', v_erasure.legal_basis));
END;
$$;
ALTER FUNCTION destroy_patient(uuid) OWNER TO dentasoft_owner;
REVOKE EXECUTE ON FUNCTION destroy_patient(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION destroy_patient(uuid) TO dentasoft_app;

-- Why a blocked patient was exported (M04-T08, S12): the application cannot write the details of an audit entry, so
-- the legal export calls this function, which records the reason, a code of a closed list, about the patient.
CREATE FUNCTION record_blocked_patient_export(p_patient_id uuid, p_reason text)
    RETURNS void
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = pg_catalog, pg_temp
AS
$$
DECLARE
    v_tenant uuid := NULLIF(current_setting('app.tenant_id', true), '')::uuid;
    v_actor  uuid := NULLIF(current_setting('app.user_id', true), '')::uuid;
BEGIN
    IF v_tenant IS NULL OR v_actor IS NULL THEN
        RAISE EXCEPTION 'a blocked patient is exported by a user of the active clinic (app.tenant_id, app.user_id)'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF p_reason IS NULL OR p_reason NOT IN ('CLAIM', 'JUDICIAL_PROCEEDING', 'AUTHORITY_REQUEST') THEN
        RAISE EXCEPTION 'unknown reason for a legal export' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.patient p
                   WHERE p.tenant_id = v_tenant AND p.id = p_patient_id AND p.blocked_at IS NOT NULL) THEN
        RAISE EXCEPTION 'no blocked patient with that id in the active clinic' USING ERRCODE = 'no_data_found';
    END IF;

    INSERT INTO public.audit_log (id, tenant_id, actor_type, actor_id, action, entity_type, entity_id, outcome,
                                  details)
    VALUES (uuidv7(), v_tenant, 'USER', v_actor, 'READ', 'PATIENT', p_patient_id, 'SUCCESS',
            jsonb_build_object('subtype', 'BLOCKED_PATIENT_EXPORTED', 'reason', p_reason));
END;
$$;
ALTER FUNCTION record_blocked_patient_export(uuid, text) OWNER TO dentasoft_owner;
REVOKE EXECUTE ON FUNCTION record_blocked_patient_export(uuid, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION record_blocked_patient_export(uuid, text) TO dentasoft_app;

-- 6. Reapplying a destruction after a restore.
--
-- A restored backup brings back the patients destroyed after it was made. Each destruction leaves a record in the
-- object storage ({clinic}/erasures/{erasure}.json, identifiers and dates only), which a restore of the database does not
-- touch; infra/staging/reaplicar-destrucciones.sh gives each one to this function, as the owner, and then deletes the
-- patient's objects.
--
-- The record is the JSON PatientStorage writes (camelCase keys: erasureId, clinicId, patientId, legalBasis,
-- lastCareDate, retentionYears, eligibleFrom, blockedAt, blockedBy, blockingMonths, destroyedAt, destroyedBy). The
-- script also passes the clinic and erasure of the object's key and the patient it read from the record, and deletes
-- that patient's objects: the record must name the same ones, so a record with repeated keys, which jsonb and the
-- script would read differently, is refused. The clinic becomes the transaction's: the owner is subject to Row Level
-- Security, so nothing outside that clinic is reached.
--
-- Whoever can write in the bucket can write a record, so a record is only applied if destroy_patient could have made
-- it: at least 15 years of retention, eligible at their end, blocked after that, destroyed after the blocking period
-- and not in the future. A copy made after the block has the block's record, which must agree with it, when and by
-- whom included. A copy made before has the patient: no care after the record's last care, and no fewer years than
-- the clinic keeps. A patient under an active legal hold in the copy is left alone: the operator checks it with the
-- clinic.
--
-- Returns what it did: REAPPLIED; ALREADY_DONE, a destruction already recorded as done, left as it is, so running it
-- again, or after a copy that already had it, changes nothing; or LEGAL_HOLD.
--
-- Not SECURITY DEFINER and not granted to the application: only the owner runs it, from the operator's session. What
-- it deletes is what destroy_patient deletes (delete_patient_rows), and the record is stored as destroyed, with the
-- values of the storage's copy, in place of the open one a copy made after the block has, or as a new one when the copy
-- is older than the block. The audit entry is the system's.
CREATE FUNCTION reapply_patient_destruction(p_clinic_id uuid, p_erasure_id uuid, p_patient_id uuid, p_record jsonb)
    RETURNS text
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
DECLARE
    v_erasure      uuid        := (p_record ->> 'erasureId')::uuid;
    v_tenant       uuid        := (p_record ->> 'clinicId')::uuid;
    v_patient      uuid        := (p_record ->> 'patientId')::uuid;
    v_basis        text        := p_record ->> 'legalBasis';
    v_last_care    date        := (p_record ->> 'lastCareDate')::date;
    v_years        smallint    := (p_record ->> 'retentionYears')::smallint;
    v_eligible     date        := (p_record ->> 'eligibleFrom')::date;
    v_blocked_at   timestamptz := (p_record ->> 'blockedAt')::timestamptz;
    v_blocked_by   uuid        := (p_record ->> 'blockedBy')::uuid;
    v_months       smallint    := (p_record ->> 'blockingMonths')::smallint;
    v_destroyed_at timestamptz := (p_record ->> 'destroyedAt')::timestamptz;
    v_destroyed_by uuid        := (p_record ->> 'destroyedBy')::uuid;
    v_existing     public.patient_erasure%ROWTYPE;
    v_known        boolean;
    v_zone         text;
    v_copy_care    timestamptz;
BEGIN
    IF num_nulls(v_erasure, v_tenant, v_patient, v_basis, v_last_care, v_years, v_eligible, v_blocked_at, v_blocked_by,
                 v_months, v_destroyed_at, v_destroyed_by) > 0
    THEN
        RAISE EXCEPTION 'the destruction record is incomplete'
            USING ERRCODE = 'invalid_parameter_value';
    END IF;
    IF v_tenant IS DISTINCT FROM p_clinic_id OR v_erasure IS DISTINCT FROM p_erasure_id
        OR v_patient IS DISTINCT FROM p_patient_id
    THEN
        RAISE EXCEPTION 'the destruction record does not match its key'
            USING ERRCODE = 'invalid_parameter_value';
    END IF;
    IF v_basis <> 'RETENTION_EXPIRED' OR v_years < 15 OR v_eligible <> (v_last_care + make_interval(years => v_years))::date
        OR v_blocked_at < v_eligible OR v_months < 1
        OR v_destroyed_at < v_blocked_at + make_interval(months => v_months) OR v_destroyed_at > now()
    THEN
        RAISE EXCEPTION 'the destruction record has dates destroy_patient would not have written'
            USING ERRCODE = 'invalid_parameter_value';
    END IF;

    PERFORM set_config('app.tenant_id', v_tenant::text, true);

    -- Locks the record, so two runs of the same destruction do not run together.
    SELECT * INTO v_existing
    FROM public.patient_erasure e
    WHERE e.tenant_id = v_tenant AND e.patient_id = v_patient
        FOR UPDATE;
    v_known := FOUND;
    IF v_known THEN
        -- The copy has the block: the record must be that block's.
        IF v_existing.id <> v_erasure OR v_existing.legal_basis <> v_basis OR v_existing.last_care_date <> v_last_care
            OR v_existing.retention_years <> v_years OR v_existing.eligible_from <> v_eligible
            OR v_existing.blocked_at IS DISTINCT FROM v_blocked_at OR v_existing.blocked_by IS DISTINCT FROM v_blocked_by
        THEN
            RAISE EXCEPTION 'patient % has another erasure record', v_patient
                USING ERRCODE = 'integrity_constraint_violation';
        END IF;
        IF v_existing.destroyed_at IS NOT NULL THEN
            RETURN 'ALREADY_DONE';
        END IF;
    ELSE
        -- The copy is older than the block: what it knows of the patient must not contradict the record. No care after
        -- the record's last care. The clinic's zone and retention period may have changed since the copy: the care is
        -- compared with two days of margin (zones go from UTC-12 to UTC+14, so the same instant can fall two days
        -- later in another one), and the years only with the legal minimum (the clinic may have lowered them to 15). A patient the copy does not have yet
        -- (or a clinic it does not have) has nothing to contradict it, and nothing to delete.
        SELECT c.timezone INTO v_zone FROM public.clinic c WHERE c.id = v_tenant;
        v_copy_care := public.patient_last_care(v_tenant, v_patient);
        IF (v_copy_care IS NOT NULL AND (v_copy_care AT TIME ZONE coalesce(v_zone, 'UTC'))::date > v_last_care + 2)
            OR v_years < 15
        THEN
            RAISE EXCEPTION 'the restored copy contradicts the destruction record of patient %', v_patient
                USING ERRCODE = 'integrity_constraint_violation';
        END IF;
    END IF;

    IF EXISTS (SELECT 1 FROM public.patient_legal_hold h
               WHERE h.tenant_id = v_tenant AND h.patient_id = v_patient AND h.released_at IS NULL) THEN
        RETURN 'LEGAL_HOLD';
    END IF;

    PERFORM public.delete_patient_rows(v_tenant, v_patient);

    IF v_known THEN
        UPDATE public.patient_erasure e
        SET blocking_months = v_months,
            destroyed_at    = v_destroyed_at,
            destroyed_by    = v_destroyed_by,
            updated_at      = now(),
            updated_by      = NULL,
            version         = e.version + 1
        WHERE e.id = v_existing.id;
    ELSE
        INSERT INTO public.patient_erasure (id, tenant_id, patient_id, legal_basis, last_care_date, retention_years,
                                            eligible_from, blocked_at, blocked_by, blocking_months, destroyed_at,
                                            destroyed_by, created_at, created_by, updated_at, updated_by, version)
        VALUES (v_erasure, v_tenant, v_patient, v_basis, v_last_care, v_years, v_eligible, v_blocked_at, v_blocked_by,
                v_months, v_destroyed_at, v_destroyed_by, now(), NULL, now(), NULL, 1);
    END IF;

    INSERT INTO public.audit_log (id, tenant_id, actor_type, actor_id, action, entity_type, entity_id, outcome,
                                  details)
    VALUES (uuidv7(), v_tenant, 'SYSTEM', NULL, 'DELETE', 'PATIENT', v_patient, 'SUCCESS',
            jsonb_build_object('subtype', 'PATIENT_DESTRUCTION_REAPPLIED', 'erasure', v_erasure::text,
                               'legalBasis', v_basis));
    RETURN 'REAPPLIED';
END;
$$;
ALTER FUNCTION reapply_patient_destruction(uuid, uuid, uuid, jsonb) OWNER TO dentasoft_owner;
REVOKE EXECUTE ON FUNCTION reapply_patient_destruction(uuid, uuid, uuid, jsonb) FROM PUBLIC;

-- 7. Minimum retention of 15 years. The owner is subject to Row Level Security and there is no active clinic here, so
-- the clinics are visited one by one, as TenancyMigrationTests.dataMigrationsMustLoopOverClinics shows: only the clinic
-- table stops forcing it, and only for this transaction.
DO
$$
    DECLARE
        v_clinic uuid;
    BEGIN
        ALTER TABLE clinic NO FORCE ROW LEVEL SECURITY;
        FOR v_clinic IN SELECT id FROM clinic
            LOOP
                PERFORM set_config('app.tenant_id', v_clinic::text, true);
                INSERT INTO audit_log (id, tenant_id, actor_type, actor_id, action, entity_type, entity_id, outcome,
                                       details)
                SELECT uuidv7(), s.tenant_id, 'SYSTEM', NULL, 'UPDATE', 'CLINIC_SETTINGS', s.id, 'SUCCESS',
                       jsonb_build_object('subtype', 'CLINIC_RETENTION_CHANGED', 'before', s.retention_years,
                                          'after', 15)
                FROM clinic_settings s
                WHERE s.retention_years < 15;
                UPDATE clinic_settings
                SET retention_years = 15,
                    updated_at      = now(),
                    updated_by      = NULL,
                    version         = version + 1
                WHERE retention_years < 15;
            END LOOP;
        ALTER TABLE clinic FORCE ROW LEVEL SECURITY;
        PERFORM set_config('app.tenant_id', '', true);
    END
$$;
