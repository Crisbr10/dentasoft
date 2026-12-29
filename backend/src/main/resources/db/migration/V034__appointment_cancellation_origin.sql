-- Where the cancellation of an appointment was made from (M04-T10, ADR 0043).
--
-- Runs as dentasoft_owner.
--
-- - AGENDA: someone cancelled it in the agenda, whoever its patient is, deactivated ones included.
-- - PATIENT_DEACTIVATION: it was cancelled by its patient's deactivation, or from the record of a deactivated patient.
--
-- The rows written before this migration keep NULL: nobody stored where they came from, and nothing is made up. That is
-- why the constraint that asks every cancellation for its origin is NOT VALID: PostgreSQL checks it for each new row
-- and never for the ones that were there. It must never be validated (VALIDATE CONSTRAINT): it would fail, and the
-- history is not edited to make it pass.
--
-- The table is still insert and read only, under the same Row Level Security (V028): the new column gives no UPDATE.
--
-- To undo it by hand, as the owner, in one transaction (the origins are lost):
--   ALTER TABLE appointment_status_history DROP COLUMN cancellation_origin;
--   DELETE FROM flyway_schema_history WHERE version = '034';

ALTER TABLE appointment_status_history
    ADD COLUMN cancellation_origin varchar(30),
    ADD CONSTRAINT appointment_status_history_cancellation_origin_check
        CHECK (cancellation_origin IN ('AGENDA', 'PATIENT_DEACTIVATION')),
    ADD CONSTRAINT appointment_status_history_origin_only_cancelled_check
        CHECK (cancellation_origin IS NULL OR to_status = 'CANCELLED'),
    ADD CONSTRAINT appointment_status_history_origin_required_check
        CHECK (to_status <> 'CANCELLED' OR cancellation_origin IS NOT NULL) NOT VALID;
