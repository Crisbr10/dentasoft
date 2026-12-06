-- Patients of a clinic (M04-T01): the record, its contacts, the medical history and the allergies.
--
-- Runs as dentasoft_owner. Named after FHIR where there is an equivalent: Patient, Patient.contact,
-- AllergyIntolerance. Consents (FHIR Consent) come with M04-T04.
--
-- Sensitive columns are encrypted by the application before they get here (AES-256-GCM, ADR 0026): the national
-- identity document, the medical history and the allergies. Each holds `v<key version>:<base64>`, and a CHECK
-- refuses anything else, so a value in clear cannot be stored there by mistake. The keys are not in the database:
-- whoever reads a backup or the tables reads no value of these columns. Names, telephone, email and address stay in
-- clear: the clinic searches by them (M04-T02).
--
-- Nothing here is ever deleted (no DELETE, by V001's default privileges): a patient and their clinical data are
-- soft-deleted with deleted_at (M04-T05).
--
-- To undo it by hand, as the owner: DROP TABLE allergy; DROP TABLE medical_history; DROP TABLE patient_contact;
-- DROP TABLE patient;

CREATE TABLE patient
(
    id                 uuid PRIMARY KEY,
    tenant_id          uuid         NOT NULL REFERENCES clinic (id),
    -- The number of the clinical record («número de historia»), consecutive within the clinic. The application
    -- assigns it (M04-T02).
    record_number      bigint       NOT NULL,
    given_name         varchar(100) NOT NULL,
    family_name        varchar(150) NOT NULL,
    birth_date         date,
    -- FHIR administrative gender.
    sex                varchar(10)  NOT NULL DEFAULT 'UNKNOWN',
    -- DNI, NIE or passport, encrypted. Searched through national_id_hash, never by this column.
    national_id        text,
    -- Blind index of national_id: HMAC-SHA256 of the normalized document together with the clinic, with a key of its
    -- own. Equal documents give equal indexes inside a clinic, and different ones in two clinics.
    national_id_hash   char(64),
    phone              varchar(20),
    email              varchar(254),
    address_line       varchar(200),
    postal_code        varchar(10),
    city               varchar(100),
    province           varchar(100),
    -- ISO 3166-1 alpha-2.
    country_code       char(2),
    -- Language the clinic writes to the patient in, as an ISO 639-1 code. NULL: the clinic's.
    preferred_language char(2),
    deleted_at         timestamptz,
    created_at         timestamptz  NOT NULL,
    created_by         uuid,
    updated_at         timestamptz  NOT NULL,
    updated_by         uuid,
    version            bigint       NOT NULL DEFAULT 0,
    CONSTRAINT patient_record_number_check CHECK (record_number > 0),
    CONSTRAINT patient_sex_check CHECK (sex IN ('MALE', 'FEMALE', 'OTHER', 'UNKNOWN')),
    CONSTRAINT patient_national_id_encrypted_check CHECK (national_id ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT patient_national_id_hash_check CHECK (national_id_hash ~ '^[0-9a-f]{64}$'),
    -- The document and its index always go together: one without the other would be found by no search, or by one
    -- that cannot be checked.
    CONSTRAINT patient_national_id_indexed_check CHECK ((national_id IS NULL) = (national_id_hash IS NULL)),
    CONSTRAINT patient_country_code_check CHECK (country_code ~ '^[A-Z]{2}$'),
    CONSTRAINT patient_preferred_language_check CHECK (preferred_language ~ '^[a-z]{2}$'),
    -- One record number per clinic. Also an index that starts with tenant_id.
    CONSTRAINT patient_tenant_id_record_number_key UNIQUE (tenant_id, record_number),
    -- What a composite foreign key needs to point at: a patient of the same clinic (as in V015).
    CONSTRAINT patient_tenant_id_id_key UNIQUE (tenant_id, id)
);

-- Search by document: an equality on the index, which decrypts nothing. Not unique: two records of the same person
-- are a possible duplicate the clinic is warned about (M04-T02), not an error.
CREATE INDEX patient_tenant_id_national_id_hash_idx ON patient (tenant_id, national_id_hash)
    WHERE national_id_hash IS NOT NULL;

CREATE INDEX patient_tenant_id_family_name_given_name_idx ON patient (tenant_id, family_name, given_name);

-- The application updates neither the id nor the creation columns, and a record keeps its number.
REVOKE UPDATE ON patient FROM dentasoft_app;
GRANT UPDATE (tenant_id, given_name, family_name, birth_date, sex, national_id, national_id_hash, phone, email,
              address_line, postal_code, city, province, country_code, preferred_language, deleted_at, updated_at,
              updated_by, version) ON patient TO dentasoft_app;

SELECT enable_tenant_isolation('patient');

-- Other people to reach about a patient (FHIR Patient.contact): a minor's guardian, a relative, who to call in an
-- emergency.
CREATE TABLE patient_contact
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES clinic (id),
    patient_id uuid         NOT NULL,
    kind       varchar(20)  NOT NULL,
    name       varchar(200) NOT NULL,
    phone      varchar(20),
    deleted_at timestamptz,
    created_at timestamptz  NOT NULL,
    created_by uuid,
    updated_at timestamptz  NOT NULL,
    updated_by uuid,
    version    bigint       NOT NULL DEFAULT 0,
    CONSTRAINT patient_contact_kind_check CHECK (kind IN ('GUARDIAN', 'FAMILY', 'EMERGENCY')),
    -- The patient is the same clinic's. Patients are never deleted, so the reference never breaks.
    CONSTRAINT patient_contact_patient_fkey FOREIGN KEY (tenant_id, patient_id) REFERENCES patient (tenant_id, id)
);

CREATE INDEX patient_contact_tenant_id_patient_id_idx ON patient_contact (tenant_id, patient_id);

-- A contact never moves to another patient.
REVOKE UPDATE ON patient_contact FROM dentasoft_app;
GRANT UPDATE (tenant_id, kind, name, phone, deleted_at, updated_at, updated_by, version)
    ON patient_contact TO dentasoft_app;

SELECT enable_tenant_isolation('patient_contact');

-- What the clinic knows about the patient's health before treating them: one row per patient, every text encrypted.
CREATE TABLE medical_history
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid        NOT NULL REFERENCES clinic (id),
    patient_id  uuid        NOT NULL,
    -- Past and present conditions («antecedentes»), encrypted.
    conditions  text,
    -- Medication the patient takes, encrypted.
    medications text,
    -- Anything else the practitioner should know («observaciones»), encrypted.
    notes       text,
    deleted_at  timestamptz,
    created_at  timestamptz NOT NULL,
    created_by  uuid,
    updated_at  timestamptz NOT NULL,
    updated_by  uuid,
    version     bigint      NOT NULL DEFAULT 0,
    CONSTRAINT medical_history_conditions_encrypted_check
        CHECK (conditions ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT medical_history_medications_encrypted_check
        CHECK (medications ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT medical_history_notes_encrypted_check CHECK (notes ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    -- One history per patient. Also the index that starts with tenant_id.
    CONSTRAINT medical_history_tenant_id_patient_id_key UNIQUE (tenant_id, patient_id),
    CONSTRAINT medical_history_patient_fkey FOREIGN KEY (tenant_id, patient_id) REFERENCES patient (tenant_id, id)
);

-- A history never moves to another patient.
REVOKE UPDATE ON medical_history FROM dentasoft_app;
GRANT UPDATE (tenant_id, conditions, medications, notes, deleted_at, updated_at, updated_by, version)
    ON medical_history TO dentasoft_app;

SELECT enable_tenant_isolation('medical_history');

-- Allergies and intolerances of a patient (FHIR AllergyIntolerance). What the patient is allergic to is health data
-- as much as the notes about it: both are encrypted. The severity stays in clear, so the serious ones can be shown as
-- an alert without decrypting anything (M04-T03).
CREATE TABLE allergy
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL REFERENCES clinic (id),
    patient_id uuid        NOT NULL,
    -- The substance, encrypted.
    substance  text        NOT NULL,
    severity   varchar(20) NOT NULL,
    -- Reaction and anything else worth knowing, encrypted.
    notes      text,
    deleted_at timestamptz,
    created_at timestamptz NOT NULL,
    created_by uuid,
    updated_at timestamptz NOT NULL,
    updated_by uuid,
    version    bigint      NOT NULL DEFAULT 0,
    CONSTRAINT allergy_severity_check CHECK (severity IN ('MILD', 'MODERATE', 'SEVERE')),
    CONSTRAINT allergy_substance_encrypted_check CHECK (substance ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT allergy_notes_encrypted_check CHECK (notes ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT allergy_patient_fkey FOREIGN KEY (tenant_id, patient_id) REFERENCES patient (tenant_id, id)
);

CREATE INDEX allergy_tenant_id_patient_id_idx ON allergy (tenant_id, patient_id);

-- An allergy never moves to another patient.
REVOKE UPDATE ON allergy FROM dentasoft_app;
GRANT UPDATE (tenant_id, substance, severity, notes, deleted_at, updated_at, updated_by, version)
    ON allergy TO dentasoft_app;

SELECT enable_tenant_isolation('allergy');
