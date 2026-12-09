-- Documents of a patient and the stored objects left without one (M05-T02, ADR 0032 and 0033).
--
-- Runs as dentasoft_owner. document holds the metadata of a file uploaded for a patient; its content is in the S3
-- storage under {tenant_id}/patients/{patient_id}/{content_id}. content_id is generated before the upload, because
-- the content is stored before the row exists: the key never holds the file's name nor any data of the patient.
--
-- The file's original name can hold the patient's name, so it is encrypted by the application (AES-256-GCM,
-- ADR 0026) like the other personal data.
--
-- A document is served only when its scan_status is CLEAN. It starts as PENDING_SCAN and stays so while ClamAV does
-- not answer; INFECTED and SCAN_FAILED are final: a trigger refuses to leave them, or to leave CLEAN, so nothing found
-- or not checked is ever turned into clean.
--
-- A document is never deleted (no DELETE by V001's default privileges): a deactivation sets deleted_at with a reason
-- from a closed list, and the content stays in the storage until the physical deletion (M04-T08). The application can
-- only update the scan and deactivation columns; what was uploaded is never changed.
--
-- storage_orphan lists objects stored without their document row (the insert failed after the upload), for the
-- physical deletion. Insert and read only.
--
-- To undo it by hand, as the owner, in one transaction (the documents' metadata is lost, their content stays in the
-- storage):
--   DROP TABLE storage_orphan; DROP TABLE document; DROP FUNCTION keep_final_document_scan_status();
--   DELETE FROM flyway_schema_history WHERE version = '025';

CREATE TABLE document
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES clinic (id),
    patient_id      uuid         NOT NULL,
    category        varchar(20)  NOT NULL,
    -- Last segment of the storage key, generated before the upload.
    content_id      uuid         NOT NULL,
    -- The file's name as uploaded, encrypted. Never in the storage key nor in a log.
    original_name   text         NOT NULL,
    -- Detected from the content (Apache Tika), never taken from the name or the browser.
    media_type      varchar(50)  NOT NULL,
    size_bytes      bigint       NOT NULL,
    sha256          char(64)     NOT NULL,
    scan_status     varchar(20)  NOT NULL,
    scan_attempts   integer      NOT NULL DEFAULT 0,
    -- When the retry job tries again a PENDING_SCAN document.
    next_scan_at    timestamptz,
    scanned_at      timestamptz,
    -- The name of the ClamAV signature that was found (INFECTED or SCAN_FAILED). Never data of the patient.
    scan_signature  varchar(200),
    deleted_at      timestamptz,
    deletion_reason varchar(30),
    deleted_by      uuid,
    created_at      timestamptz  NOT NULL,
    created_by      uuid,
    updated_at      timestamptz  NOT NULL,
    updated_by      uuid,
    version         bigint       NOT NULL DEFAULT 0,
    CONSTRAINT document_category_check
        CHECK (category IN ('RADIOGRAPH', 'PHOTO', 'REPORT', 'OTHER', 'CONSENT', 'QUOTE')),
    CONSTRAINT document_original_name_encrypted_check CHECK (original_name ~ '^v[0-9]{1,6}:[A-Za-z0-9+/]+={0,2}$'),
    CONSTRAINT document_media_type_check CHECK (media_type IN ('image/jpeg', 'image/png', 'application/pdf')),
    CONSTRAINT document_size_bytes_check CHECK (size_bytes > 0),
    CONSTRAINT document_sha256_check CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT document_scan_status_check CHECK (scan_status IN ('PENDING_SCAN', 'CLEAN', 'INFECTED', 'SCAN_FAILED')),
    CONSTRAINT document_scan_attempts_check CHECK (scan_attempts >= 0),
    CONSTRAINT document_next_scan_at_check CHECK ((next_scan_at IS NOT NULL) = (scan_status = 'PENDING_SCAN')),
    CONSTRAINT document_scanned_at_check CHECK ((scanned_at IS NULL) = (scan_status = 'PENDING_SCAN')),
    CONSTRAINT document_scan_signature_check
        CHECK (scan_signature IS NULL OR scan_status IN ('INFECTED', 'SCAN_FAILED')),
    CONSTRAINT document_deletion_reason_check
        CHECK (deletion_reason IN ('ENTERED_IN_ERROR', 'WRONG_PATIENT', 'DUPLICATE', 'INFECTED')),
    CONSTRAINT document_deleted_check CHECK ((deleted_at IS NULL) = (deletion_reason IS NULL)),
    CONSTRAINT document_patient_fkey FOREIGN KEY (tenant_id, patient_id) REFERENCES patient (tenant_id, id),
    -- One document per stored object; also an index that starts with tenant_id.
    CONSTRAINT document_tenant_id_content_id_key UNIQUE (tenant_id, content_id)
);

-- The documents of a patient, newest first.
CREATE INDEX document_tenant_id_patient_id_created_at_idx ON document (tenant_id, patient_id, created_at DESC);

-- What the retry job looks for, clinic by clinic.
CREATE INDEX document_tenant_id_next_scan_at_idx ON document (tenant_id, next_scan_at)
    WHERE scan_status = 'PENDING_SCAN';

-- The quarantine of a clinic.
CREATE INDEX document_tenant_id_quarantined_idx ON document (tenant_id, created_at DESC)
    WHERE scan_status IN ('INFECTED', 'SCAN_FAILED');

-- What was uploaded is never changed: only the scan and the deactivation.
REVOKE UPDATE ON document FROM dentasoft_app;
GRANT UPDATE (scan_status, scan_attempts, next_scan_at, scanned_at, scan_signature, deleted_at, deletion_reason,
              deleted_by, updated_at, updated_by, version) ON document TO dentasoft_app;

SELECT enable_tenant_isolation('document');

-- CLEAN, INFECTED and SCAN_FAILED are final.
CREATE FUNCTION keep_final_document_scan_status() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.scan_status <> 'PENDING_SCAN' AND NEW.scan_status <> OLD.scan_status THEN
        RAISE EXCEPTION 'The scan status % of a document is final', OLD.scan_status
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER document_scan_status_final
    BEFORE UPDATE OF scan_status ON document
    FOR EACH ROW
EXECUTE FUNCTION keep_final_document_scan_status();

CREATE TABLE storage_orphan
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES clinic (id),
    -- The object key: identifiers only.
    storage_key varchar(200) NOT NULL,
    reason      varchar(30)  NOT NULL,
    created_at  timestamptz  NOT NULL,
    created_by  uuid,
    updated_at  timestamptz  NOT NULL,
    updated_by  uuid,
    version     bigint       NOT NULL DEFAULT 0,
    CONSTRAINT storage_orphan_storage_key_check
        CHECK (storage_key ~ '^[0-9a-f-]{36}/patients/[0-9a-f-]{36}/[0-9a-f-]{36}$'),
    CONSTRAINT storage_orphan_reason_check CHECK (reason IN ('DOCUMENT_NOT_SAVED')),
    -- Also the index that starts with tenant_id.
    CONSTRAINT storage_orphan_tenant_id_storage_key_key UNIQUE (tenant_id, storage_key)
);

-- Insert and read only.
REVOKE UPDATE ON storage_orphan FROM dentasoft_app;

SELECT enable_tenant_isolation('storage_orphan');
