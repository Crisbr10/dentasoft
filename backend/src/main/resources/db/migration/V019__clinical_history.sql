-- Medical history and allergies with their history of changes (M04-T03).
--
-- Runs as dentasoft_owner. Clinical data is never overwritten: medical_history and allergy (V016) keep the current
-- state, and every insert or update of them adds a full copy of the new state to medical_history_version or
-- allergy_version, which the application can only insert into and read (no UPDATE, and no DELETE by V001's default
-- privileges). The previous versions therefore stay intact. who made each change and when are the copy's created_by
-- and created_at; record_version is the version of the record it copies.
--
-- The copies are encrypted like the record (AES-256-GCM, ADR 0026), each column with its own context
-- (allergy_version.substance, not allergy.substance): the application encrypts them again, it does not copy the
-- record's ciphertext.
--
-- No change goes without its copy: a deferred constraint trigger on each record checks, when the transaction commits,
-- that every update raised the record's version and that the version it leaves has its copy, with the same severity,
-- withdrawal and confirmation. An update that kept the version would otherwise reuse the old copy. The same triggers keep
-- the allergy status consistent: a patient confirmed with no known allergies has no allergy in use. Both checks read
-- under the clinic's Row Level Security, at commit, in the same transaction.
--
-- "No known allergies" is not "nobody asked": medical_history.no_known_allergies_confirmed_at/_by record that a
-- practitioner checked it. Without that confirmation and without allergies in use, the allergy status is unknown.
--
-- Allergies of unknown severity get severity UNKNOWN: they are shown as an alert, like the severe ones.
--
-- To undo it by hand, as the owner, in one transaction (the copies are lost: export them first if they matter):
--   DROP TRIGGER allergy_version_required ON allergy; DROP TRIGGER medical_history_version_required ON medical_history;
--   DROP FUNCTION require_allergy_version(); DROP FUNCTION require_medical_history_version();
--   DROP TABLE allergy_version; DROP TABLE medical_history_version;
--   UPDATE allergy SET severity = 'SEVERE' WHERE severity = 'UNKNOWN'; (with each clinic's app.tenant_id set)
--   ALTER TABLE allergy DROP CONSTRAINT allergy_severity_check; and add V016's again;
--   ALTER TABLE allergy DROP CONSTRAINT allergy_tenant_id_id_key;
--   ALTER TABLE medical_history DROP CONSTRAINT medical_history_tenant_id_id_key;
--   REVOKE UPDATE (no_known_allergies_confirmed_at, no_known_allergies_confirmed_by) ON medical_history
--   FROM dentasoft_app;
--   ALTER TABLE medical_history DROP COLUMN no_known_allergies_confirmed_at, DROP COLUMN no_known_allergies_confirmed_by;
--   DELETE FROM flyway_schema_history WHERE version = '019';

ALTER TABLE medical_history
    ADD COLUMN no_known_allergies_confirmed_at timestamptz,
    ADD COLUMN no_known_allergies_confirmed_by uuid,
    ADD CONSTRAINT medical_history_no_known_allergies_check
        CHECK ((no_known_allergies_confirmed_at IS NULL) = (no_known_allergies_confirmed_by IS NULL)),
    -- Target of the copies' composite foreign key, so a copy never points to another clinic's record.
    ADD CONSTRAINT medical_history_tenant_id_id_key UNIQUE (tenant_id, id);

GRANT UPDATE (no_known_allergies_confirmed_at, no_known_allergies_confirmed_by) ON medical_history TO dentasoft_app;

ALTER TABLE allergy
    DROP CONSTRAINT allergy_severity_check,
    ADD CONSTRAINT allergy_severity_check CHECK (severity IN ('MILD', 'MODERATE', 'SEVERE', 'UNKNOWN')),
    ADD CONSTRAINT allergy_tenant_id_id_key UNIQUE (tenant_id, id);

CREATE TABLE medical_history_version
(
    id                              uuid PRIMARY KEY,
    tenant_id                       uuid        NOT NULL REFERENCES clinic (id),
    medical_history_id              uuid        NOT NULL,
    record_version                  bigint      NOT NULL,
    change                          varchar(20) NOT NULL,
    -- Encrypted, as in medical_history.
    conditions                      text,
    medications                     text,
    notes                           text,
    no_known_allergies_confirmed_at timestamptz,
    no_known_allergies_confirmed_by uuid,
    created_at                      timestamptz NOT NULL,
    created_by                      uuid,
    updated_at                      timestamptz NOT NULL,
    updated_by                      uuid,
    version                         bigint      NOT NULL DEFAULT 0,
    CONSTRAINT medical_history_version_change_check CHECK (change IN ('CREATED', 'UPDATED')),
    CONSTRAINT medical_history_version_conditions_encrypted_check
        CHECK (conditions ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT medical_history_version_medications_encrypted_check
        CHECK (medications ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT medical_history_version_notes_encrypted_check CHECK (notes ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT medical_history_version_no_known_allergies_check
        CHECK ((no_known_allergies_confirmed_at IS NULL) = (no_known_allergies_confirmed_by IS NULL)),
    -- One copy per version of the record. Also the index that starts with tenant_id.
    CONSTRAINT medical_history_version_tenant_id_record_key UNIQUE (tenant_id, medical_history_id, record_version),
    CONSTRAINT medical_history_version_record_fkey FOREIGN KEY (tenant_id, medical_history_id)
        REFERENCES medical_history (tenant_id, id)
);

-- Insert and read only: a copy is never changed.
REVOKE UPDATE ON medical_history_version FROM dentasoft_app;

SELECT enable_tenant_isolation('medical_history_version');

CREATE TABLE allergy_version
(
    id                uuid PRIMARY KEY,
    tenant_id         uuid        NOT NULL REFERENCES clinic (id),
    allergy_id        uuid        NOT NULL,
    record_version    bigint      NOT NULL,
    change            varchar(20) NOT NULL,
    -- Encrypted, as in allergy.
    substance         text        NOT NULL,
    severity          varchar(20) NOT NULL,
    notes             text,
    withdrawal_reason varchar(30),
    created_at        timestamptz NOT NULL,
    created_by        uuid,
    updated_at        timestamptz NOT NULL,
    updated_by        uuid,
    version           bigint      NOT NULL DEFAULT 0,
    CONSTRAINT allergy_version_change_check CHECK (change IN ('CREATED', 'UPDATED', 'WITHDRAWN')),
    CONSTRAINT allergy_version_severity_check CHECK (severity IN ('MILD', 'MODERATE', 'SEVERE', 'UNKNOWN')),
    CONSTRAINT allergy_version_substance_encrypted_check
        CHECK (substance ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT allergy_version_notes_encrypted_check CHECK (notes ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    -- A closed list: free text could hold health data.
    CONSTRAINT allergy_version_withdrawal_reason_check
        CHECK (withdrawal_reason IN ('ENTERED_IN_ERROR', 'RESOLVED', 'REFUTED')),
    CONSTRAINT allergy_version_withdrawal_check CHECK ((change = 'WITHDRAWN') = (withdrawal_reason IS NOT NULL)),
    CONSTRAINT allergy_version_tenant_id_record_key UNIQUE (tenant_id, allergy_id, record_version),
    CONSTRAINT allergy_version_record_fkey FOREIGN KEY (tenant_id, allergy_id) REFERENCES allergy (tenant_id, id)
);

REVOKE UPDATE ON allergy_version FROM dentasoft_app;

SELECT enable_tenant_isolation('allergy_version');

-- Runs at commit for every insert or update of medical_history: an update must raise the version, the version left
-- must have its copy, and a patient confirmed with no known allergies must have no allergy in use. SECURITY INVOKER:
-- it reads as the application, under the clinic's Row Level Security. The messages carry no clinical data.
CREATE FUNCTION require_medical_history_version()
    RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
BEGIN
    IF TG_OP = 'UPDATE' AND NOT coalesce(NEW.version > OLD.version, false) THEN
        RAISE EXCEPTION 'medical history % was updated without a new version', NEW.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NOT EXISTS (SELECT 1
                   FROM public.medical_history_version v
                   WHERE v.tenant_id = NEW.tenant_id
                     AND v.medical_history_id = NEW.id
                     AND v.record_version = NEW.version
                     AND v.no_known_allergies_confirmed_at IS NOT DISTINCT FROM NEW.no_known_allergies_confirmed_at
                     AND v.no_known_allergies_confirmed_by IS NOT DISTINCT FROM NEW.no_known_allergies_confirmed_by)
    THEN
        RAISE EXCEPTION 'medical history % version % has no copy in medical_history_version', NEW.id, NEW.version
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.no_known_allergies_confirmed_at IS NOT NULL AND EXISTS (SELECT 1
                                                                   FROM public.allergy a
                                                                   WHERE a.tenant_id = NEW.tenant_id
                                                                     AND a.patient_id = NEW.patient_id
                                                                     AND a.deleted_at IS NULL)
    THEN
        RAISE EXCEPTION 'medical history % is confirmed with no known allergies but has allergies in use', NEW.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER medical_history_version_required
    AFTER INSERT OR UPDATE
    ON medical_history
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
EXECUTE FUNCTION require_medical_history_version();

-- The same for allergy: an update must raise the version, the copy must have the version's severity and withdrawal, and an allergy in use cannot sit
-- next to a confirmation of no known allergies.
CREATE FUNCTION require_allergy_version()
    RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
BEGIN
    IF TG_OP = 'UPDATE' AND NOT coalesce(NEW.version > OLD.version, false) THEN
        RAISE EXCEPTION 'allergy % was updated without a new version', NEW.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NOT EXISTS (SELECT 1
                   FROM public.allergy_version v
                   WHERE v.tenant_id = NEW.tenant_id
                     AND v.allergy_id = NEW.id
                     AND v.record_version = NEW.version
                     AND v.severity = NEW.severity
                     AND (v.change = 'WITHDRAWN') = (NEW.deleted_at IS NOT NULL))
    THEN
        RAISE EXCEPTION 'allergy % version % has no copy in allergy_version', NEW.id, NEW.version
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.deleted_at IS NULL AND EXISTS (SELECT 1
                                          FROM public.medical_history h
                                          WHERE h.tenant_id = NEW.tenant_id
                                            AND h.patient_id = NEW.patient_id
                                            AND h.no_known_allergies_confirmed_at IS NOT NULL)
    THEN
        RAISE EXCEPTION 'allergy % is in use but its patient is confirmed with no known allergies', NEW.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER allergy_version_required
    AFTER INSERT OR UPDATE
    ON allergy
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
EXECUTE FUNCTION require_allergy_version();
