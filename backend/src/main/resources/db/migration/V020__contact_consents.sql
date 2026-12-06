-- Consents to contact patients and the legal texts they accept (M04-T04, ADR 0028).
--
-- Runs as dentasoft_owner. A consent is for communications only (appointment reminders, service notices, marketing)
-- on one channel (email, WhatsApp, SMS): the clinical data is not processed on consent, so nothing here gates it.
--
-- Both tables are insert-only: the application keeps INSERT and SELECT (no UPDATE, and no DELETE by V001's default
-- privileges). A legal text is corrected by publishing a new version; a consent is changed by adding a grant or a
-- revocation. The current state of a patient, purpose and channel is its row with the highest sequence_number, and no
-- row at all means "no".
--
-- Who recorded each row and when are its created_by and created_at. updated_at, updated_by and version exist because
-- every entity has them (BaseEntity); they never change.
--
-- To undo it by hand, as the owner, in one transaction (the consents are lost: export them first if they matter):
--   DROP TABLE consent_record; DROP TABLE consent_text;
--   ALTER TABLE patient_contact DROP CONSTRAINT patient_contact_tenant_id_patient_id_id_kind_key;
--   DELETE FROM flyway_schema_history WHERE version = '020';

-- Target of the representative's composite foreign key: a guardian of the same clinic and patient.
ALTER TABLE patient_contact
    ADD CONSTRAINT patient_contact_tenant_id_patient_id_id_kind_key UNIQUE (tenant_id, patient_id, id, kind);

CREATE TABLE consent_text
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL REFERENCES clinic (id),
    purpose    varchar(30) NOT NULL,
    -- ISO 639-1, as patient.preferred_language.
    language   char(2)     NOT NULL,
    -- The text's version, numbered per clinic, purpose and language. Not the entity's optimistic lock (version).
    text_version integer   NOT NULL,
    body       text        NOT NULL,
    created_at timestamptz NOT NULL,
    created_by uuid,
    updated_at timestamptz NOT NULL,
    updated_by uuid,
    version    bigint      NOT NULL DEFAULT 0,
    CONSTRAINT consent_text_purpose_check
        CHECK (purpose IN ('APPOINTMENT_REMINDERS', 'SERVICE_NOTICES', 'MARKETING')),
    CONSTRAINT consent_text_language_check CHECK (language ~ '^[a-z]{2}$'),
    CONSTRAINT consent_text_text_version_check CHECK (text_version > 0),
    CONSTRAINT consent_text_body_check CHECK (length(btrim(body)) > 0 AND length(body) <= 20000),
    -- One number per version, assigned by the application; also the index that starts with tenant_id.
    CONSTRAINT consent_text_tenant_id_purpose_language_version_key UNIQUE (tenant_id, purpose, language, text_version),
    -- Target of the consents' composite foreign key: a text of the same clinic and purpose.
    CONSTRAINT consent_text_tenant_id_id_purpose_key UNIQUE (tenant_id, id, purpose)
);

-- Insert and read only: a published text is never changed.
REVOKE UPDATE ON consent_text FROM dentasoft_app;

SELECT enable_tenant_isolation('consent_text');

CREATE TABLE consent_record
(
    id                        uuid PRIMARY KEY,
    tenant_id                 uuid        NOT NULL REFERENCES clinic (id),
    patient_id                uuid        NOT NULL,
    purpose                   varchar(30) NOT NULL,
    channel                   varchar(20) NOT NULL,
    action                    varchar(20) NOT NULL,
    obtained_via              varchar(20) NOT NULL,
    consent_text_id           uuid,
    representative_contact_id uuid,
    representative_kind       varchar(20),
    -- The signed document (M12). Its foreign key comes with the documents (M05).
    evidence_document_id      uuid,
    -- The order of the rows of a patient, purpose and channel: the last one is the current state, so it decides whether
    -- a grant or a revocation wins. Always assigned by the database when the row is inserted, while the patient row is
    -- locked, so it follows the order in which they commit; the application has no privilege to write it (below).
    sequence_number           bigint      NOT NULL GENERATED ALWAYS AS IDENTITY,
    created_at                timestamptz NOT NULL,
    created_by                uuid,
    updated_at                timestamptz NOT NULL,
    updated_by                uuid,
    version                   bigint      NOT NULL DEFAULT 0,
    CONSTRAINT consent_record_purpose_check
        CHECK (purpose IN ('APPOINTMENT_REMINDERS', 'SERVICE_NOTICES', 'MARKETING')),
    CONSTRAINT consent_record_channel_check CHECK (channel IN ('EMAIL', 'WHATSAPP', 'SMS')),
    CONSTRAINT consent_record_action_check CHECK (action IN ('GRANTED', 'REVOKED')),
    CONSTRAINT consent_record_obtained_via_check
        CHECK (obtained_via IN ('IN_PERSON', 'TABLET', 'WEB', 'PAPER', 'PHONE')),
    -- A grant says which text was accepted; a revocation accepts none.
    CONSTRAINT consent_record_text_check CHECK ((action = 'GRANTED') = (consent_text_id IS NOT NULL)),
    -- Only a guardian consents on the patient's behalf.
    CONSTRAINT consent_record_representative_kind_check CHECK (representative_kind = 'GUARDIAN'),
    CONSTRAINT consent_record_representative_check
        CHECK ((representative_contact_id IS NULL) = (representative_kind IS NULL)),
    CONSTRAINT consent_record_patient_fkey FOREIGN KEY (tenant_id, patient_id) REFERENCES patient (tenant_id, id),
    -- The text is the same clinic's and the same purpose's.
    CONSTRAINT consent_record_text_fkey FOREIGN KEY (tenant_id, consent_text_id, purpose)
        REFERENCES consent_text (tenant_id, id, purpose),
    -- The representative is a guardian of the same clinic and patient. While it has consents, the contact cannot
    -- change its kind.
    CONSTRAINT consent_record_representative_fkey
        FOREIGN KEY (tenant_id, patient_id, representative_contact_id, representative_kind)
            REFERENCES patient_contact (tenant_id, patient_id, id, kind)
);

-- The current state of a patient, purpose and channel: its last row. Unique, so there is always only one last row.
CREATE UNIQUE INDEX consent_record_tenant_id_patient_id_idx
    ON consent_record (tenant_id, patient_id, purpose, channel, sequence_number);

-- Insert and read only: a grant or a revocation is never changed.
REVOKE UPDATE ON consent_record FROM dentasoft_app;

-- Nor does the application choose the order: GENERATED ALWAYS alone does not stop it, because OVERRIDING SYSTEM VALUE
-- only needs INSERT. It may insert every column but sequence_number, which the identity always fills.
REVOKE INSERT ON consent_record FROM dentasoft_app;
GRANT INSERT (id, tenant_id, patient_id, purpose, channel, action, obtained_via, consent_text_id,
              representative_contact_id, representative_kind, evidence_document_id, created_at, created_by, updated_at,
              updated_by, version)
    ON consent_record TO dentasoft_app;

SELECT enable_tenant_isolation('consent_record');
