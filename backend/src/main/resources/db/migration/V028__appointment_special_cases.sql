-- Appointments without a room, overlaps allowed as a special case, and the history of statuses (M06-T02, ADR 0038).
--
-- Runs as dentasoft_owner. Changes what V027 decided (ADR 0037) in two ways:
--
--  * The room (location_id) is optional: an appointment may be given without one and get it later. While it has none
--    it never clashes in appointment_location_overlap_excl, as NULL equals nothing. That constraint does not change.
--  * A practitioner may have two appointments at the same time when one of them is marked as a special case, with its
--    reason (encrypted), who marked it and when. appointment_practitioner_overlap_excl ignores the marked ones, so the
--    database alone still refuses two unmarked appointments that overlap, and the application refuses an unmarked one
--    that overlaps a marked one (AppointmentWriter), under an advisory lock.
--
-- Marking, marking again and clearing the mark are recorded in audit_log by the database, with a subtype of their own
-- and no reason, as V023 does: the application cannot write audit_log.details (V004). The application writes no entry
-- of its own for an update that does it (@RecordedByDatabase on Appointment.specialCaseMarkedAt).
--
-- appointment_status_history holds every status an appointment has had: who gave it (created_by) and when (created_at).
--
-- To undo it by hand, as the owner, in one transaction (the history and the marks are lost). The appointments without
-- a room and the overlaps of special cases must be solved first, or the last two steps fail:
--   DROP TRIGGER appointment_special_case_insert_audit ON appointment;
--   DROP TRIGGER appointment_special_case_update_audit ON appointment;
--   DROP FUNCTION audit_appointment_special_case();
--   DROP TABLE appointment_status_history;
--   ALTER TABLE appointment DROP CONSTRAINT appointment_tenant_id_id_key,
--       DROP CONSTRAINT appointment_practitioner_overlap_excl;
--   ALTER TABLE appointment DROP COLUMN special_case, DROP COLUMN special_case_reason,
--       DROP COLUMN special_case_marked_by, DROP COLUMN special_case_marked_at;
--   ALTER TABLE appointment ALTER COLUMN location_id SET NOT NULL,
--       ADD CONSTRAINT appointment_practitioner_overlap_excl … as in V027;
--   DELETE FROM flyway_schema_history WHERE version = '028';

ALTER TABLE appointment
    ALTER COLUMN location_id DROP NOT NULL,
    ADD COLUMN special_case           boolean NOT NULL DEFAULT false,
    -- Free text: encrypted by the application (ADR 0026).
    ADD COLUMN special_case_reason    text,
    ADD COLUMN special_case_marked_by uuid,
    ADD COLUMN special_case_marked_at timestamptz,
    ADD CONSTRAINT appointment_special_case_check CHECK (
        (special_case AND special_case_reason IS NOT NULL AND special_case_marked_by IS NOT NULL
            AND special_case_marked_at IS NOT NULL)
            OR (NOT special_case AND special_case_reason IS NULL AND special_case_marked_by IS NULL
            AND special_case_marked_at IS NULL)),
    ADD CONSTRAINT appointment_special_case_reason_encrypted_check
        CHECK (special_case_reason ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    ADD CONSTRAINT appointment_tenant_id_id_key UNIQUE (tenant_id, id),
    DROP CONSTRAINT appointment_practitioner_overlap_excl;

ALTER TABLE appointment
    ADD CONSTRAINT appointment_practitioner_overlap_excl EXCLUDE USING gist (
        tenant_id WITH =, practitioner_role_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&)
        WHERE (status NOT IN ('CANCELLED', 'NO_SHOW') AND NOT special_case);

GRANT UPDATE (special_case, special_case_reason, special_case_marked_by, special_case_marked_at) ON appointment
    TO dentasoft_app;

CREATE TABLE appointment_status_history
(
    id             uuid PRIMARY KEY,
    tenant_id      uuid        NOT NULL REFERENCES clinic (id),
    appointment_id uuid        NOT NULL,
    -- NULL when the appointment was given.
    from_status    varchar(20),
    to_status      varchar(20) NOT NULL,
    created_at     timestamptz NOT NULL,
    created_by     uuid,
    updated_at     timestamptz NOT NULL,
    updated_by     uuid,
    version        bigint      NOT NULL DEFAULT 0,
    CONSTRAINT appointment_status_history_appointment_fkey FOREIGN KEY (tenant_id, appointment_id)
        REFERENCES appointment (tenant_id, id),
    CONSTRAINT appointment_status_history_from_status_check CHECK (
        from_status IN ('SCHEDULED', 'CONFIRMED', 'ARRIVED', 'IN_PROGRESS', 'FULFILLED', 'NO_SHOW', 'CANCELLED')),
    CONSTRAINT appointment_status_history_to_status_check CHECK (
        to_status IN ('SCHEDULED', 'CONFIRMED', 'ARRIVED', 'IN_PROGRESS', 'FULFILLED', 'NO_SHOW', 'CANCELLED')),
    CONSTRAINT appointment_status_history_change_check CHECK (from_status IS DISTINCT FROM to_status)
);

CREATE INDEX appointment_status_history_tenant_id_appointment_id_idx
    ON appointment_status_history (tenant_id, appointment_id, created_at);

-- Insert and read only: what happened is never edited (no DELETE, by V001's default privileges).
REVOKE UPDATE ON appointment_status_history FROM dentasoft_app;

SELECT enable_tenant_isolation('appointment_status_history');

-- An appointment marked as a special case, or no longer marked, by the application: the clinic and the appointment come
-- from the row, the user from app.user_id (TenantAwareJpaDialect). SECURITY DEFINER, as the owner, because the
-- application may not write details; the owner is subject to Row Level Security too, so the entry is only written under
-- the transaction's clinic, which is the row's. Nobody marks an appointment in another user's name.
CREATE FUNCTION audit_appointment_special_case()
    RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = pg_catalog, pg_temp
AS
$$
DECLARE
    v_actor uuid := NULLIF(current_setting('app.user_id', true), '')::uuid;
BEGIN
    IF v_actor IS NULL OR (NEW.special_case AND NEW.special_case_marked_by IS DISTINCT FROM v_actor) THEN
        RAISE EXCEPTION 'a special case is marked and cleared by the user of the transaction (app.user_id)'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    INSERT INTO public.audit_log (id, tenant_id, actor_type, actor_id, action, entity_type, entity_id, outcome,
                                  details)
    VALUES (uuidv7(), NEW.tenant_id, 'USER', v_actor, 'UPDATE', 'APPOINTMENT', NEW.id, 'SUCCESS',
            jsonb_build_object('subtype', CASE
                                              WHEN NEW.special_case THEN 'APPOINTMENT_SPECIAL_CASE_MARKED'
                                              ELSE 'APPOINTMENT_SPECIAL_CASE_CLEARED' END));
    RETURN NULL;
END;
$$;
ALTER FUNCTION audit_appointment_special_case() OWNER TO dentasoft_owner;
-- V001 already keeps new functions from PUBLIC; said again because this one runs as the owner.
REVOKE EXECUTE ON FUNCTION audit_appointment_special_case() FROM PUBLIC;

-- Besides the ordinary entry of the appointment's creation, which the application writes.
CREATE TRIGGER appointment_special_case_insert_audit
    AFTER INSERT
    ON appointment
    FOR EACH ROW
    WHEN (NEW.special_case AND current_user = 'dentasoft_app')
EXECUTE FUNCTION audit_appointment_special_case();

-- A mark is its author and its time, which the application always writes together with the reason. The reason alone is
-- no change: saving the appointment encrypts it again into another text, whoever saves it.
CREATE TRIGGER appointment_special_case_update_audit
    AFTER UPDATE OF special_case, special_case_marked_by, special_case_marked_at
    ON appointment
    FOR EACH ROW
    WHEN ((OLD.special_case_marked_at IS DISTINCT FROM NEW.special_case_marked_at
        OR OLD.special_case_marked_by IS DISTINCT FROM NEW.special_case_marked_by) AND current_user = 'dentasoft_app')
EXECUTE FUNCTION audit_appointment_special_case();
