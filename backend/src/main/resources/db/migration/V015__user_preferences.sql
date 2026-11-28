-- Personal preferences of each user (M02-T10).
--
-- Runs as dentasoft_owner. Two places, because the preferences belong to two different things:
--
-- - The interface language belongs to the person, whatever the clinic: it is needed before a clinic is chosen (the
--   clinic selector, a suspended clinic's page), and someone who works in two clinics reads the same language in
--   both. It goes in user_account, which only its own user sees (V007).
-- - The default agenda view, practitioner and treatment room only mean something inside one clinic, so they go in a
--   clinic's table, one row per user and clinic.
--
-- A NULL everywhere means the user has not chosen: the application falls back to the clinic's defaults.
--
-- To undo it by hand, as the owner: DROP TABLE user_clinic_preference; ALTER TABLE location DROP CONSTRAINT
-- location_tenant_id_id_key; ALTER TABLE practitioner_role DROP CONSTRAINT practitioner_role_tenant_id_id_key;
-- REVOKE UPDATE (language, updated_at, updated_by, version) ON user_account FROM dentasoft_app; ALTER TABLE
-- user_account DROP COLUMN language;

-- Only Spanish exists for now. A new language is a new value here and in InterfaceLanguage.
ALTER TABLE user_account
    ADD COLUMN language varchar(5),
    ADD CONSTRAINT user_account_language_check CHECK (language IN ('ES'));

-- The user changes their language, and nothing else of their account: its status stays out of reach (V007).
GRANT UPDATE (language, updated_at, updated_by, version) ON user_account TO dentasoft_app;

-- What a composite foreign key needs to point at: a row of the same clinic. The primary key alone would let a
-- preference of clinic A point at clinic B's practitioner or room.
ALTER TABLE practitioner_role
    ADD CONSTRAINT practitioner_role_tenant_id_id_key UNIQUE (tenant_id, id);
ALTER TABLE location
    ADD CONSTRAINT location_tenant_id_id_key UNIQUE (tenant_id, id);

-- A user's preferences in one clinic.
CREATE TABLE user_clinic_preference
(
    id                      uuid PRIMARY KEY,
    tenant_id               uuid        NOT NULL REFERENCES clinic (id),
    user_id                 uuid        NOT NULL,
    -- The calendar view the agenda opens with (M06-T05).
    agenda_view             varchar(10),
    -- Whose calendar, and which room's, the agenda opens with. Kept when they are deactivated later: the application
    -- then ignores them, and they count again if they are reactivated.
    default_practitioner_id uuid,
    default_location_id     uuid,
    created_at              timestamptz NOT NULL,
    created_by              uuid,
    updated_at              timestamptz NOT NULL,
    updated_by              uuid,
    version                 bigint      NOT NULL DEFAULT 0,
    CONSTRAINT user_clinic_preference_agenda_view_check CHECK (agenda_view IN ('DAY', 'WEEK')),
    -- One row per user and clinic. Also the index that starts with tenant_id.
    CONSTRAINT user_clinic_preference_tenant_id_user_id_key UNIQUE (tenant_id, user_id),
    -- Only a member of the clinic has preferences there. Memberships are never deleted (V007).
    CONSTRAINT user_clinic_preference_membership_fkey FOREIGN KEY (tenant_id, user_id)
        REFERENCES clinic_membership (tenant_id, user_id),
    -- The practitioner and the room are the same clinic's. Not checked when NULL (MATCH SIMPLE). Neither is ever
    -- deleted, so the references never break.
    CONSTRAINT user_clinic_preference_practitioner_fkey FOREIGN KEY (tenant_id, default_practitioner_id)
        REFERENCES practitioner_role (tenant_id, id),
    CONSTRAINT user_clinic_preference_location_fkey FOREIGN KEY (tenant_id, default_location_id)
        REFERENCES location (tenant_id, id)
);

-- Never deleted (no DELETE, by V001's default privileges): going back to the clinic's defaults sets the columns to
-- NULL. The application updates neither the id, the user nor the creation columns.
REVOKE UPDATE ON user_clinic_preference FROM dentasoft_app;
GRANT UPDATE (tenant_id, agenda_view, default_practitioner_id, default_location_id, updated_at, updated_by, version)
    ON user_clinic_preference TO dentasoft_app;

SELECT enable_tenant_isolation('user_clinic_preference');

-- tenant_isolation lets through every row of the active clinic. This policy is restrictive, so PostgreSQL ANDs it
-- with that one: of the clinic's rows, the application only reads, creates and changes the signed-in user's own
-- (app.user_id). Not even ADMIN_CLINICA reaches another user's preferences. Without a user, the setting is NULL or ''
-- and no row matches. Only for the application: the owner (migrations, tests) is not limited, and the platform has no
-- grant on this table.
CREATE POLICY own_preferences ON user_clinic_preference
    AS RESTRICTIVE
    FOR ALL
    TO dentasoft_app
    USING (user_id = NULLIF(current_setting('app.user_id', true), '')::uuid)
    WITH CHECK (user_id = NULLIF(current_setting('app.user_id', true), '')::uuid);
