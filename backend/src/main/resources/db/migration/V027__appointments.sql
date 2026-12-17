-- Appointments without overlaps (M06-T01, ADR 0037).
--
-- Runs as dentasoft_owner. btree_gist is a trusted extension, so the owner of the database creates it; it lets a GiST
-- index compare uuids with =, which the exclusion constraints below need.
--
-- The database itself refuses two active appointments of a clinic that overlap with the same practitioner or in the
-- same room, whatever the application checks and however many requests arrive at once. CANCELLED and NO_SHOW
-- appointments are kept but free their slot. The interval excludes its end, so an appointment may start exactly when
-- the previous one ends.
--
-- The patient, the practitioner and the room are referenced together with the clinic, so an appointment never points
-- to another clinic's record: foreign keys are checked without Row Level Security. The unique keys this needs are
-- already there (V015, V016).
--
-- To undo it by hand, as the owner, in one transaction (the appointments are lost):
--   DROP TABLE appointment;
--   DROP EXTENSION btree_gist;
--   DELETE FROM flyway_schema_history WHERE version = '027';

CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE appointment
(
    id                   uuid PRIMARY KEY,
    tenant_id            uuid        NOT NULL REFERENCES clinic (id),
    patient_id           uuid        NOT NULL,
    practitioner_role_id uuid        NOT NULL,
    -- The treatment room (gabinete).
    location_id          uuid        NOT NULL,
    starts_at            timestamptz NOT NULL,
    ends_at              timestamptz NOT NULL,
    status               varchar(20) NOT NULL,
    visit_type           varchar(20) NOT NULL,
    -- Free text about the patient: encrypted by the application (ADR 0026).
    reason               text,
    notes                text,
    created_at           timestamptz NOT NULL,
    created_by           uuid,
    updated_at           timestamptz NOT NULL,
    updated_by           uuid,
    version              bigint      NOT NULL DEFAULT 0,
    CONSTRAINT appointment_patient_fkey FOREIGN KEY (tenant_id, patient_id) REFERENCES patient (tenant_id, id),
    CONSTRAINT appointment_practitioner_role_fkey FOREIGN KEY (tenant_id, practitioner_role_id)
        REFERENCES practitioner_role (tenant_id, id),
    CONSTRAINT appointment_location_fkey FOREIGN KEY (tenant_id, location_id) REFERENCES location (tenant_id, id),
    CONSTRAINT appointment_status_check
        CHECK (status IN ('SCHEDULED', 'CONFIRMED', 'ARRIVED', 'IN_PROGRESS', 'FULFILLED', 'NO_SHOW', 'CANCELLED')),
    CONSTRAINT appointment_visit_type_check
        CHECK (visit_type IN ('FIRST_VISIT', 'CHECK_UP', 'TREATMENT', 'EMERGENCY', 'OTHER')),
    CONSTRAINT appointment_interval_check CHECK (ends_at > starts_at),
    -- Elapsed time, whatever the clock changes. Stops a wrong date from blocking a practitioner for days; it also
    -- refuses an infinite start or end.
    CONSTRAINT appointment_duration_check CHECK (ends_at - starts_at <= interval '12 hours'),
    CONSTRAINT appointment_reason_encrypted_check CHECK (reason ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT appointment_notes_encrypted_check CHECK (notes ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    -- The application reads these two names (Appointment.OVERLAP_CONSTRAINTS) to answer 409.
    CONSTRAINT appointment_practitioner_overlap_excl EXCLUDE USING gist (
        tenant_id WITH =, practitioner_role_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&)
        WHERE (status NOT IN ('CANCELLED', 'NO_SHOW')),
    CONSTRAINT appointment_location_overlap_excl EXCLUDE USING gist (
        tenant_id WITH =, location_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&)
        WHERE (status NOT IN ('CANCELLED', 'NO_SHOW'))
);

-- The calendar of an interval, and the appointments of a patient.
CREATE INDEX appointment_tenant_id_starts_at_idx ON appointment (tenant_id, starts_at);
CREATE INDEX appointment_tenant_id_patient_id_starts_at_idx ON appointment (tenant_id, patient_id, starts_at);

-- Never deleted (no DELETE, by V001's default privileges): an appointment is cancelled. Its patient never changes.
REVOKE UPDATE ON appointment FROM dentasoft_app;
GRANT UPDATE (practitioner_role_id, location_id, starts_at, ends_at, status, visit_type, reason, notes, updated_at,
              updated_by, version) ON appointment TO dentasoft_app;

SELECT enable_tenant_isolation('appointment');
