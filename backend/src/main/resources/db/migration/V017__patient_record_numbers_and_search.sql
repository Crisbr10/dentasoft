-- Record numbers and search of the active clinic's patients (M04-T02).
--
-- Runs as dentasoft_owner.
--
-- Record numbers («número de historia») come from one counter per clinic. The application increments it with
-- INSERT … ON CONFLICT DO UPDATE … RETURNING in the same transaction that inserts the patient. The row stays locked
-- until that transaction ends, so two admissions in the same clinic run one after the other and never get the same
-- number. If the admission fails, the rollback undoes the increment too, so a failed admission leaves no gap. A
-- SEQUENCE would leave one: sequences are never rolled back. Patients are never deleted (M04-T05), so no number is
-- ever freed either. patient_tenant_id_record_number_key (V016) stays as the last line of defence.
--
-- Importing patients with their own record numbers must leave the counter of their clinic at or above the highest
-- number imported; otherwise the next admission would hit that key (docs/plan/backlog-post-mvp.md).
--
-- Search: name_search and phone_search are what the application searches names and telephones by, normalized in
-- Java (no unaccent or pg_trgm). Personal data in clear, like the names and telephone they come from (V016).
--
-- To undo it by hand, as the owner: DROP TABLE patient_record_counter; DROP INDEX patient_tenant_id_phone_search_idx;
-- DROP INDEX patient_tenant_id_birth_date_idx; ALTER TABLE patient DROP COLUMN name_search, DROP COLUMN phone_search;
-- then the GRANT UPDATE of V016 on patient again.

CREATE TABLE patient_record_counter
(
    tenant_id  uuid PRIMARY KEY REFERENCES clinic (id),
    -- The last record number given in the clinic.
    last_value bigint NOT NULL,
    CONSTRAINT patient_record_counter_last_value_check CHECK (last_value > 0)
);

-- The application only ever increments the counter.
REVOKE UPDATE ON patient_record_counter FROM dentasoft_app;
GRANT UPDATE (last_value) ON patient_record_counter TO dentasoft_app;

SELECT enable_tenant_isolation('patient_record_counter');

-- Given and family name together, in lower case and without accents or other diacritics: «María Núñez» is stored as
-- «maria nunez». The application keeps it in step with the names. Patients created before this migration (none:
-- nothing created them yet) would have it empty until their names change.
ALTER TABLE patient
    ADD COLUMN name_search text NOT NULL DEFAULT '';
ALTER TABLE patient
    ALTER COLUMN name_search DROP DEFAULT;

-- The telephone with digits only and without the Spanish prefix (+34, 0034): «+34 612 34 56 78» is stored as
-- «612345678». NULL when the patient has none.
ALTER TABLE patient
    ADD COLUMN phone_search varchar(20);

ALTER TABLE patient
    ADD CONSTRAINT patient_phone_search_check CHECK (phone_search ~ '^[0-9]{1,20}$');

-- Search by telephone: an equality.
CREATE INDEX patient_tenant_id_phone_search_idx ON patient (tenant_id, phone_search)
    WHERE phone_search IS NOT NULL;

-- Possible duplicates: the same name and date of birth.
CREATE INDEX patient_tenant_id_birth_date_idx ON patient (tenant_id, birth_date)
    WHERE birth_date IS NOT NULL;

-- Searching by name looks for each word anywhere in name_search (LIKE '%…%'), which no B-tree index serves: it reads
-- the clinic's patients through the indexes above that start with tenant_id. If a clinic ever grows enough for that to
-- matter, pg_trgm with btree_gin would give a GIN index (tenant_id, name_search gin_trgm_ops).

REVOKE UPDATE ON patient FROM dentasoft_app;
GRANT UPDATE (tenant_id, given_name, family_name, name_search, birth_date, sex, national_id, national_id_hash, phone,
              phone_search, email, address_line, postal_code, city, province, country_code, preferred_language,
              deleted_at, updated_at, updated_by, version) ON patient TO dentasoft_app;
