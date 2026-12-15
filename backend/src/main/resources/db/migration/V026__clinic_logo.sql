-- The clinic's logo (M05-T06, ADR 0036).
--
-- Runs as dentasoft_owner. clinic_logo holds the metadata of a logo uploaded by a clinic administrator. Its content is
-- in the S3 storage under two keys built from content_id, generated before the upload:
--   {tenant_id}/logo-uploads/{content_id}  the file as it was uploaded; never served, deleted once checked;
--   {tenant_id}/logo/{content_id}          the clean copy: the image decoded and encoded again as PNG, without its
--                                          metadata (EXIF, GPS, text chunks) or anything appended. Only this is served.
--
-- A logo starts as PENDING_SCAN. ClamAV scans the uploaded file first; only a clean one is decoded and encoded again,
-- and then it is CLEAN. INFECTED, SCAN_FAILED and INVALID_IMAGE (it could not be decoded) are final, like CLEAN: a
-- trigger refuses to leave them.
--
-- A clinic has at most one logo being checked and one CLEAN logo, its active one. The previous logo is shown until
-- the new one is CLEAN, and is then deleted in the same transaction.
--
-- A logo is not clinical data nor personal data: its rows are deleted for real (DELETE is granted here, unlike
-- document), and so are their objects in the storage.
--
-- storage_orphan now also takes the logo's keys: a logo stored without its row, or an object that could not be
-- deleted.
--
-- To undo it by hand, as the owner, in one transaction (the logos' objects stay in the storage):
--   DELETE FROM storage_orphan WHERE reason <> 'DOCUMENT_NOT_SAVED';
--   ALTER TABLE storage_orphan DROP CONSTRAINT storage_orphan_storage_key_check,
--       DROP CONSTRAINT storage_orphan_reason_check,
--       ADD CONSTRAINT storage_orphan_storage_key_check
--           CHECK (storage_key ~ '^[0-9a-f-]{36}/patients/[0-9a-f-]{36}/[0-9a-f-]{36}$'),
--       ADD CONSTRAINT storage_orphan_reason_check CHECK (reason IN ('DOCUMENT_NOT_SAVED'));
--   DROP TABLE clinic_logo; DROP FUNCTION keep_final_clinic_logo_status();
--   DELETE FROM flyway_schema_history WHERE version = '026';

CREATE TABLE clinic_logo
(
    id               uuid PRIMARY KEY,
    tenant_id        uuid        NOT NULL REFERENCES clinic (id),
    -- Last segment of both storage keys, generated before the upload.
    content_id       uuid        NOT NULL,
    -- Of the uploaded file, detected from the content (Apache Tika).
    media_type       varchar(50) NOT NULL,
    size_bytes       bigint      NOT NULL,
    sha256           char(64)    NOT NULL,
    -- In pixels, read from the image's header before it is stored.
    width            integer     NOT NULL,
    height           integer     NOT NULL,
    status           varchar(20) NOT NULL,
    scan_attempts    integer     NOT NULL DEFAULT 0,
    -- When the retry job tries again a PENDING_SCAN logo.
    next_scan_at     timestamptz,
    scanned_at       timestamptz,
    -- The name of the ClamAV signature that was found (INFECTED or SCAN_FAILED).
    scan_signature   varchar(200),
    -- Of the clean copy, only once CLEAN.
    clean_size_bytes bigint,
    clean_sha256     char(64),
    created_at       timestamptz NOT NULL,
    created_by       uuid,
    updated_at       timestamptz NOT NULL,
    updated_by       uuid,
    version          bigint      NOT NULL DEFAULT 0,
    CONSTRAINT clinic_logo_media_type_check CHECK (media_type IN ('image/jpeg', 'image/png')),
    CONSTRAINT clinic_logo_size_bytes_check CHECK (size_bytes > 0),
    CONSTRAINT clinic_logo_sha256_check CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT clinic_logo_dimensions_check CHECK (width > 0 AND height > 0),
    CONSTRAINT clinic_logo_status_check
        CHECK (status IN ('PENDING_SCAN', 'CLEAN', 'INFECTED', 'SCAN_FAILED', 'INVALID_IMAGE')),
    CONSTRAINT clinic_logo_scan_attempts_check CHECK (scan_attempts >= 0),
    CONSTRAINT clinic_logo_next_scan_at_check CHECK ((next_scan_at IS NOT NULL) = (status = 'PENDING_SCAN')),
    CONSTRAINT clinic_logo_scanned_at_check CHECK ((scanned_at IS NULL) = (status = 'PENDING_SCAN')),
    CONSTRAINT clinic_logo_scan_signature_check
        CHECK (scan_signature IS NULL OR status IN ('INFECTED', 'SCAN_FAILED')),
    -- The clean copy exists exactly when the logo is CLEAN.
    CONSTRAINT clinic_logo_clean_size_bytes_check
        CHECK ((clean_size_bytes IS NOT NULL) = (status = 'CLEAN') AND clean_size_bytes > 0),
    CONSTRAINT clinic_logo_clean_sha256_check
        CHECK ((clean_sha256 IS NOT NULL) = (status = 'CLEAN') AND clean_sha256 ~ '^[0-9a-f]{64}$'),
    -- One logo per stored object; also an index that starts with tenant_id.
    CONSTRAINT clinic_logo_tenant_id_content_id_key UNIQUE (tenant_id, content_id)
);

-- At most one logo being checked per clinic.
CREATE UNIQUE INDEX clinic_logo_tenant_id_pending_key ON clinic_logo (tenant_id) WHERE status = 'PENDING_SCAN';

-- At most one active logo per clinic.
CREATE UNIQUE INDEX clinic_logo_tenant_id_clean_key ON clinic_logo (tenant_id) WHERE status = 'CLEAN';

-- What the retry job looks for, clinic by clinic.
CREATE INDEX clinic_logo_tenant_id_next_scan_at_idx ON clinic_logo (tenant_id, next_scan_at)
    WHERE status = 'PENDING_SCAN';

-- What was uploaded is never changed: only the scan and its clean copy. A logo can be deleted.
REVOKE UPDATE ON clinic_logo FROM dentasoft_app;
GRANT UPDATE (status, scan_attempts, next_scan_at, scanned_at, scan_signature, clean_size_bytes, clean_sha256,
              updated_at, updated_by, version) ON clinic_logo TO dentasoft_app;
GRANT DELETE ON clinic_logo TO dentasoft_app;

SELECT enable_tenant_isolation('clinic_logo');

-- CLEAN, INFECTED, SCAN_FAILED and INVALID_IMAGE are final.
CREATE FUNCTION keep_final_clinic_logo_status() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.status <> 'PENDING_SCAN' AND NEW.status <> OLD.status THEN
        RAISE EXCEPTION 'The status % of a logo is final', OLD.status
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER clinic_logo_status_final
    BEFORE UPDATE OF status ON clinic_logo
    FOR EACH ROW
EXECUTE FUNCTION keep_final_clinic_logo_status();

ALTER TABLE storage_orphan
    DROP CONSTRAINT storage_orphan_storage_key_check,
    DROP CONSTRAINT storage_orphan_reason_check,
    ADD CONSTRAINT storage_orphan_storage_key_check
        CHECK (storage_key ~ '^[0-9a-f-]{36}/patients/[0-9a-f-]{36}/[0-9a-f-]{36}$'
            OR storage_key ~ '^[0-9a-f-]{36}/(logo|logo-uploads)/[0-9a-f-]{36}$'),
    ADD CONSTRAINT storage_orphan_reason_check
        CHECK (reason IN ('DOCUMENT_NOT_SAVED', 'LOGO_NOT_SAVED', 'LOGO_NOT_DELETED'));
