-- How the agenda opens and what its colours follow (M06-T05, ADR 0041).
--
-- Runs as dentasoft_owner.
--
-- - agenda_view gets a third view, DAY_ROOM: one day with a column for each treatment room. DAY is one day with a
--   column for each practitioner, and WEEK the week of one practitioner. No stored preference changes.
-- - agenda_color_by is what the colours of the appointments follow for each user: their practitioner or their status.
--   NULL means the user has not chosen, and the practitioner applies.
-- - default_agenda_view is the view the clinic chose for whoever has not chosen one. It was always the day, so every
--   clinic starts with it.
--
-- The policies do not change: a user still reaches their own preferences only (V015). The platform gets nothing: it
-- creates a clinic's settings with the column defaults (V002).
--
-- To undo it by hand, as the owner, in one transaction (what users and clinics chose here is lost). Both tables force
-- Row Level Security, and app.tenant_id is one clinic: run the UPDATE for each clinic, or the constraint is refused.
--   UPDATE user_clinic_preference SET agenda_view = NULL WHERE agenda_view = 'DAY_ROOM';
--   ALTER TABLE user_clinic_preference DROP COLUMN agenda_color_by,
--       DROP CONSTRAINT user_clinic_preference_agenda_view_check,
--       ADD CONSTRAINT user_clinic_preference_agenda_view_check CHECK (agenda_view IN ('DAY', 'WEEK'));
--   ALTER TABLE clinic_settings DROP COLUMN default_agenda_view;
--   DELETE FROM flyway_schema_history WHERE version = '033';

ALTER TABLE user_clinic_preference
    DROP CONSTRAINT user_clinic_preference_agenda_view_check,
    ADD CONSTRAINT user_clinic_preference_agenda_view_check CHECK (agenda_view IN ('DAY', 'DAY_ROOM', 'WEEK')),
    ADD COLUMN agenda_color_by varchar(12),
    ADD CONSTRAINT user_clinic_preference_agenda_color_by_check
        CHECK (agenda_color_by IN ('PRACTITIONER', 'STATUS'));

-- V015 grants UPDATE column by column.
GRANT UPDATE (agenda_color_by) ON user_clinic_preference TO dentasoft_app;

ALTER TABLE clinic_settings
    ADD COLUMN default_agenda_view varchar(10) NOT NULL DEFAULT 'DAY',
    ADD CONSTRAINT clinic_settings_default_agenda_view_check
        CHECK (default_agenda_view IN ('DAY', 'DAY_ROOM', 'WEEK'));
