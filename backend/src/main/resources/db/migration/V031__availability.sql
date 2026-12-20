-- Practitioner schedules, blocks and the settings of the free-slot search (M06-T03, ADR 0040).
--
-- Runs as dentasoft_owner.
--
-- practitioner_schedule is the weekly schedule of a practitioner: slots of a day of the week in the clinic's own wall
-- clock, as clinic_hours_of_operation (V003), so `time` without time zone, valid between two dates (valid_to NULL:
-- with no end). The database refuses two slots of the same practitioner and day that overlap while their validity
-- periods cross; a slot that ends exactly when the next one starts is allowed. That a slot lies inside the clinic's
-- opening hours is checked by the application, which also intersects both when it searches.
--
-- availability_block is a period when a practitioner, a room or the whole clinic is not available: a holiday,
-- holidays, training. Unlike a schedule it happens once, so it is a pair of points in time (timestamptz). Its reason is
-- a closed list with no free text, so a block never carries personal data.
--
-- Neither is clinical data, but both are kept when removed (deleted_at) so the audit log can always point to them; the
-- application gets no DELETE (TenancyMigrationTests). The practitioner, the room and the scope never change.
--
-- clinic_settings gets the step of the grid of free slots (they start at multiples of it, in minutes from midnight of
-- the clinic's wall clock; every allowed value divides an hour) and the time when the afternoon starts.
--
-- To undo it by hand, as the owner, in one transaction (schedules and blocks are lost):
--   DROP TABLE availability_block;
--   DROP TABLE practitioner_schedule;
--   ALTER TABLE clinic_settings DROP COLUMN slot_step_minutes, DROP COLUMN afternoon_starts_at;
--   DELETE FROM flyway_schema_history WHERE version = '031';

CREATE TABLE practitioner_schedule
(
    id                   uuid PRIMARY KEY,
    tenant_id            uuid        NOT NULL REFERENCES clinic (id),
    practitioner_role_id uuid        NOT NULL,
    -- ISO 8601: 1 = Monday … 7 = Sunday, as java.time.DayOfWeek.
    day_of_week          smallint    NOT NULL,
    start_time           time        NOT NULL,
    end_time             time        NOT NULL,
    valid_from           date        NOT NULL,
    valid_to             date,
    deleted_at           timestamptz,
    deleted_by           uuid,
    created_at           timestamptz NOT NULL,
    created_by           uuid,
    updated_at           timestamptz NOT NULL,
    updated_by           uuid,
    version              bigint      NOT NULL DEFAULT 0,
    CONSTRAINT practitioner_schedule_practitioner_role_fkey FOREIGN KEY (tenant_id, practitioner_role_id)
        REFERENCES practitioner_role (tenant_id, id),
    CONSTRAINT practitioner_schedule_day_of_week_check CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT practitioner_schedule_times_check CHECK (start_time < end_time),
    -- Whole minutes: the grid of free slots works in minutes.
    CONSTRAINT practitioner_schedule_minutes_check
        CHECK (extract(second FROM start_time) = 0 AND extract(second FROM end_time) = 0),
    CONSTRAINT practitioner_schedule_validity_check CHECK (valid_to >= valid_from),
    CONSTRAINT practitioner_schedule_deleted_check CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    -- The application reads this name (PractitionerSchedule.OVERLAP_CONSTRAINT) to answer 409. A day of 2000 turns the
    -- two times into a range: only the times are compared.
    CONSTRAINT practitioner_schedule_overlap_excl EXCLUDE USING gist (
        tenant_id WITH =, practitioner_role_id WITH =, day_of_week WITH =,
        tsrange(date '2000-01-03' + start_time, date '2000-01-03' + end_time, '[)') WITH &&,
        daterange(valid_from, valid_to, '[]') WITH &&)
        WHERE (deleted_at IS NULL)
);

CREATE INDEX practitioner_schedule_tenant_id_practitioner_idx
    ON practitioner_schedule (tenant_id, practitioner_role_id, day_of_week);

REVOKE UPDATE ON practitioner_schedule FROM dentasoft_app;
GRANT UPDATE (start_time, end_time, valid_from, valid_to, deleted_at, deleted_by, updated_at, updated_by, version)
    ON practitioner_schedule TO dentasoft_app;

SELECT enable_tenant_isolation('practitioner_schedule');

CREATE TABLE availability_block
(
    id                   uuid PRIMARY KEY,
    tenant_id            uuid        NOT NULL REFERENCES clinic (id),
    -- PRACTITIONER: practitioner_role_id; ROOM: location_id; CLINIC: neither.
    scope                varchar(20) NOT NULL,
    practitioner_role_id uuid,
    location_id          uuid,
    reason               varchar(20) NOT NULL,
    starts_at            timestamptz NOT NULL,
    ends_at              timestamptz NOT NULL,
    deleted_at           timestamptz,
    deleted_by           uuid,
    created_at           timestamptz NOT NULL,
    created_by           uuid,
    updated_at           timestamptz NOT NULL,
    updated_by           uuid,
    version              bigint      NOT NULL DEFAULT 0,
    CONSTRAINT availability_block_practitioner_role_fkey FOREIGN KEY (tenant_id, practitioner_role_id)
        REFERENCES practitioner_role (tenant_id, id),
    CONSTRAINT availability_block_location_fkey FOREIGN KEY (tenant_id, location_id) REFERENCES location (tenant_id, id),
    CONSTRAINT availability_block_scope_check CHECK (
        (scope = 'PRACTITIONER' AND practitioner_role_id IS NOT NULL AND location_id IS NULL)
            OR (scope = 'ROOM' AND location_id IS NOT NULL AND practitioner_role_id IS NULL)
            OR (scope = 'CLINIC' AND practitioner_role_id IS NULL AND location_id IS NULL)),
    CONSTRAINT availability_block_reason_check CHECK (reason IN ('HOLIDAY', 'VACATION', 'TRAINING', 'OTHER')),
    CONSTRAINT availability_block_interval_check CHECK (ends_at > starts_at),
    -- Elapsed time; also refuses an infinite start or end.
    CONSTRAINT availability_block_duration_check CHECK (ends_at - starts_at <= interval '366 days'),
    CONSTRAINT availability_block_deleted_check CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

-- The blocks of an interval.
CREATE INDEX availability_block_tenant_id_starts_at_idx ON availability_block (tenant_id, starts_at);

REVOKE UPDATE ON availability_block FROM dentasoft_app;
GRANT UPDATE (reason, starts_at, ends_at, deleted_at, deleted_by, updated_at, updated_by, version)
    ON availability_block TO dentasoft_app;

SELECT enable_tenant_isolation('availability_block');

ALTER TABLE clinic_settings
    ADD COLUMN slot_step_minutes   smallint NOT NULL DEFAULT 15,
    ADD COLUMN afternoon_starts_at time     NOT NULL DEFAULT '14:00',
    ADD CONSTRAINT clinic_settings_slot_step_minutes_check CHECK (slot_step_minutes IN (5, 10, 15, 20, 30, 60)),
    ADD CONSTRAINT clinic_settings_afternoon_starts_at_check CHECK (extract(second FROM afternoon_starts_at) = 0);
