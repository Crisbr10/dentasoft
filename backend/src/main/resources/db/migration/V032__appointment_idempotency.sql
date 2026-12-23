-- The request that gave each appointment, so repeating it does not give another (#266, ADR 0042).
--
-- Runs as dentasoft_owner.
--
-- idempotency_key is the UUID the client sent with the request, unique in its clinic: a request with a key the clinic
-- already has answers with that appointment, or is refused if it asks for something else. idempotency_fingerprint is
-- what tells: an HMAC-SHA256, with the key of the blind indexes, of what the request asked for. Not a plain hash,
-- which would let anyone who reads the table try reasons until one matches, and not the appointment itself, which may
-- have changed since.
--
-- The appointments given before this migration have neither. Both are written with the appointment and never change:
-- the application has no UPDATE on them, as V027 grants it column by column.
--
-- To undo it by hand, as the owner, in one transaction (a request repeated afterwards may give a second appointment):
--   ALTER TABLE appointment DROP COLUMN idempotency_key, DROP COLUMN idempotency_fingerprint;
--   DELETE FROM flyway_schema_history WHERE version = '032';

ALTER TABLE appointment
    ADD COLUMN idempotency_key         uuid,
    ADD COLUMN idempotency_fingerprint char(64),
    ADD CONSTRAINT appointment_idempotency_check
        CHECK ((idempotency_key IS NULL) = (idempotency_fingerprint IS NULL)),
    ADD CONSTRAINT appointment_idempotency_fingerprint_check CHECK (idempotency_fingerprint ~ '^[0-9a-f]{64}$');

-- The application reads this name (Appointment.IDEMPOTENCY_KEY_UNIQUE) to answer 422.
CREATE UNIQUE INDEX appointment_tenant_id_idempotency_key_idx ON appointment (tenant_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
