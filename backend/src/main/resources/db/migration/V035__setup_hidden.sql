-- Whether a user hid the list «Pon en marcha tu clínica» of the home page (M00-T29).
--
-- Runs as dentasoft_owner.
--
-- One more preference of a user in one clinic (V015), so it follows them to any computer and says nothing about
-- another clinic or another administrator of this one. Everyone starts with the list in sight. What is done in the
-- list is never stored: it is always read from the clinic's own data.
--
-- The policies do not change: a user still reaches their own preferences only.
--
-- To undo it by hand, as the owner, in one transaction (only who hid the list is lost):
--   ALTER TABLE user_clinic_preference DROP COLUMN setup_hidden;
--   DELETE FROM flyway_schema_history WHERE version = '035';

ALTER TABLE user_clinic_preference
    ADD COLUMN setup_hidden boolean NOT NULL DEFAULT false;

-- V015 grants UPDATE column by column.
GRANT UPDATE (setup_hidden) ON user_clinic_preference TO dentasoft_app;
