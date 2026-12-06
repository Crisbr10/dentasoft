-- Several clinic roles per membership (M02-T13, ADR 0015).
--
-- Runs as dentasoft_owner. clinic_membership.role (one role) becomes clinic_membership.roles, an array of one or more
-- roles in a fixed order and without repetitions. The membership row stays one per user and clinic, so the composite
-- foreign keys of practitioner_role (V012) and user_preferences (V015) to (tenant_id, user_id) are unchanged, and so is
-- the row everything else locks and versions: changing roles is an UPDATE of the membership, recorded in audit_log.
--
-- Every member keeps exactly their role: ALTER COLUMN … USING ARRAY[role] converts each row as the table is rewritten.
-- That is DDL, not an UPDATE, so Row Level Security does not apply to it (dentasoft_owner has NOBYPASSRLS and the table
-- FORCEs RLS: an UPDATE without an active clinic would change no row and report no error).
--
-- PostgreSQL refuses to change the type of a column that a policy reads, so the policies that read role are first set
-- to false, inside this same transaction, and then rewritten to read roles: invited_insert on user_account (V010) and
-- platform_select, platform_insert and platform_update on clinic_membership (V013). Their names, commands and roles do
-- not change. The functions guard_membership_acceptance (V011) and guard_platform_first_admin (V013) are replaced: PL/pgSQL
-- bodies are not checked until they run.
--
-- Changing a membership's roles is recorded with the set before and the set after (audit_log.details) by the database
-- itself: the trigger clinic_membership_roles_audit takes both sets from the row, never from a parameter. The
-- application still cannot write details (V004), so not even hand-written SQL can put text there.
--
-- To undo it by hand, as the owner, in one transaction:
--
-- 1. List the memberships that would lose roles: SELECT id, tenant_id, roles FROM clinic_membership WHERE
--    cardinality(roles) > 1; each keeps only its first role in the order below (ADMIN_CLINICA first).
-- 2. ALTER POLICY invited_insert ON user_account WITH CHECK (false); and the same for platform_insert (WITH CHECK),
--    platform_select (USING) and platform_update (USING and WITH CHECK) ON clinic_membership.
-- 3. ALTER TABLE clinic_membership DROP CONSTRAINT clinic_membership_roles_check;
--    ALTER TABLE clinic_membership ALTER COLUMN roles TYPE varchar(20) USING roles[1];
--    ALTER TABLE clinic_membership RENAME COLUMN roles TO role; and add V007's clinic_membership_role_check again.
-- 4. Run V010's ALTER POLICY invited_insert, V013's expressions of the three platform policies (ALTER POLICY … USING /
--    WITH CHECK), V011's CREATE OR REPLACE FUNCTION guard_membership_acceptance() and V013's guard_platform_first_admin()
--    and its trigger platform_first_admin (BEFORE INSERT OR UPDATE OF active).
-- 5. DROP FUNCTION clinic_roles_valid(varchar[]) (its EXECUTE grants go with it); REVOKE UPDATE (role) ON
--    clinic_membership FROM dentasoft_platform, which V013 never gave it. Column grants follow a renamed column, so
--    step 3 keeps the others.
-- 6. DROP TRIGGER clinic_membership_roles_audit ON clinic_membership; DROP FUNCTION audit_clinic_membership_roles();
--    the application records the changes of roles again only after it writes their details itself, as before M02-T13.
--    ALTER TABLE audit_log DROP CONSTRAINT audit_log_details_codes_check, or keep it; the entries with details stay.
-- 7. DELETE FROM flyway_schema_history WHERE version = '18';

-- Whether roles is a valid set of clinic roles: at least one, only the roles of docs/plan/configuracion.md, each once,
-- in the order of ClinicRole. One order means two equal sets are equal arrays, which the policies and Hibernate's dirty
-- checking compare. A NULL element never matches, so it fails too.
CREATE FUNCTION clinic_roles_valid(roles varchar[])
    RETURNS boolean
    LANGUAGE sql
    IMMUTABLE
    STRICT
    PARALLEL SAFE
    SET search_path = pg_catalog, pg_temp
RETURN cardinality(roles) >= 1
    AND roles = ARRAY(SELECT known.name
                      FROM unnest(ARRAY ['ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION', 'FACTURACION']::varchar[])
                               WITH ORDINALITY AS known(name, ord)
                      WHERE known.name = ANY (roles)
                      ORDER BY known.ord);
-- V001 revokes EXECUTE on new functions from PUBLIC. The CHECK runs it as whoever writes the row: the application and
-- the platform. It reads nothing and only compares its argument with a fixed list.
GRANT EXECUTE ON FUNCTION clinic_roles_valid(varchar[]) TO dentasoft_app, dentasoft_platform;

-- 1. Policies that read role stop reading it for the rest of this transaction.
ALTER POLICY invited_insert ON user_account WITH CHECK (false);
ALTER POLICY platform_select ON clinic_membership USING (false);
ALTER POLICY platform_insert ON clinic_membership WITH CHECK (false);
ALTER POLICY platform_update ON clinic_membership USING (false) WITH CHECK (false);

-- 2. The column.
ALTER TABLE clinic_membership DROP CONSTRAINT clinic_membership_role_check;
ALTER TABLE clinic_membership ALTER COLUMN role TYPE varchar(20)[] USING ARRAY [role]::varchar(20)[];
ALTER TABLE clinic_membership RENAME COLUMN role TO roles;
ALTER TABLE clinic_membership
    ADD CONSTRAINT clinic_membership_roles_check CHECK (clinic_roles_valid(roles));
COMMENT ON COLUMN clinic_membership.roles IS 'One or more clinic roles, each once, in the order of ClinicRole (V018).';

-- Column grants follow the renamed column; stated again so this file says who may write roles.
GRANT UPDATE (roles) ON clinic_membership TO dentasoft_app;

-- 3. The policies again, reading roles.

-- V010: only an active, accepted ADMIN_CLINICA of the active clinic creates an invited user's account.
ALTER POLICY invited_insert ON user_account
    WITH CHECK (
    status = 'ACTIVE'
        AND created_by = NULLIF(current_setting('app.user_id', true), '')::uuid
        AND updated_by = created_by
        AND EXISTS (SELECT 1
                    FROM clinic_membership m
                    WHERE m.tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
                      AND m.user_id = NULLIF(current_setting('app.user_id', true), '')::uuid
                      AND m.active
                      AND m.accepted_at IS NOT NULL
                      AND 'ADMIN_CLINICA' = ANY (m.roles))
    );

-- V013: the platform sees the memberships that include ADMIN_CLINICA, and nothing else.
ALTER POLICY platform_select ON clinic_membership
    USING ('ADMIN_CLINICA' = ANY (roles));

-- V013: the platform invites a clinic's first administrator. The invitation always includes ADMIN_CLINICA and may add
-- ODONTOLOGO or HIGIENISTA, for the dentist or hygienist who owns the clinic and is its only administrator: no one
-- changes their own roles, so no one else could add them later (M02-T13). Nothing else: the platform never gives
-- RECEPCION or FACTURACION, and never reads clinical data itself (ADR 0011).
ALTER POLICY platform_insert ON clinic_membership
    WITH CHECK (
    'ADMIN_CLINICA' = ANY (roles)
        AND roles <@ ARRAY ['ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA']::varchar[]
        AND active
        AND accepted_at IS NULL
        AND created_by = NULLIF(current_setting('app.user_id', true), '')::uuid
        AND updated_by = created_by
        AND user_id <> NULLIF(current_setting('app.user_id', true), '')::uuid
    );

-- V013: cancelling a pending invitation or inviting the same person again, now possibly with other roles under the same
-- rule as platform_insert. Only pending rows, before and after.
ALTER POLICY platform_update ON clinic_membership
    USING ('ADMIN_CLINICA' = ANY (roles) AND accepted_at IS NULL)
    WITH CHECK (
    'ADMIN_CLINICA' = ANY (roles)
        AND roles <@ ARRAY ['ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA']::varchar[]
        AND accepted_at IS NULL
        AND updated_by = NULLIF(current_setting('app.user_id', true), '')::uuid
        AND user_id <> NULLIF(current_setting('app.user_id', true), '')::uuid
    );

GRANT SELECT (roles) ON clinic_membership TO dentasoft_platform;
GRANT INSERT (roles) ON clinic_membership TO dentasoft_platform;
GRANT UPDATE (roles) ON clinic_membership TO dentasoft_platform;

-- 4. The guards.

-- V011: accepting an invitation changes nothing else, roles included. The roles of the invitation are the roles of the
-- membership once accepted: nothing copies them, they are already there.
CREATE OR REPLACE FUNCTION guard_membership_acceptance()
    RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
BEGIN
    IF current_user = 'dentasoft_owner' OR NEW.accepted_at IS NULL THEN
        RETURN NEW;
    END IF;
    IF TG_OP = 'INSERT' THEN
        RAISE EXCEPTION 'a membership is created pending' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF NEW.accepted_at IS DISTINCT FROM OLD.accepted_at
        AND (OLD.accepted_at IS NOT NULL
            OR NEW.user_id IS DISTINCT FROM NULLIF(current_setting('app.user_id', true), '')::uuid
            OR NEW.roles IS DISTINCT FROM OLD.roles
            OR NEW.active IS DISTINCT FROM OLD.active) THEN
        RAISE EXCEPTION 'only its user accepts a membership, once, and nothing else changes'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END;
$$;

-- V013: "only while the clinic has no administrator", now for memberships that include ADMIN_CLINICA. Unchanged
-- otherwise: see V013 for why it locks the clinic's row and refuses REPEATABLE READ.
CREATE OR REPLACE FUNCTION guard_platform_first_admin()
    RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
BEGIN
    IF current_user <> 'dentasoft_platform' THEN
        RETURN NEW;
    END IF;
    -- The platform changes the roles of an invitation only when it invites again (a cancelled one becomes active), so
    -- the rule below is checked every time. Never in place: that would reach the administrator invitations of a clinic
    -- that already has its own administrator.
    IF TG_OP = 'UPDATE' AND NEW.roles IS DISTINCT FROM OLD.roles AND (OLD.active OR NOT NEW.active) THEN
        RAISE EXCEPTION 'the platform changes the roles of an invitation only when it invites again'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF (TG_OP = 'UPDATE' AND NEW.active = OLD.active) OR (TG_OP = 'INSERT' AND NOT NEW.active) THEN
        RETURN NEW;
    END IF;
    IF current_setting('transaction_isolation') = 'repeatable read' THEN
        RAISE EXCEPTION 'the first administrator of a clinic is changed in READ COMMITTED or SERIALIZABLE only'
            USING ERRCODE = 'invalid_transaction_state';
    END IF;
    PERFORM 1 FROM public.clinic c WHERE c.id = NEW.tenant_id FOR NO KEY UPDATE;
    IF NEW.active THEN
        IF EXISTS (SELECT 1
                   FROM public.clinic_membership m
                   WHERE m.tenant_id = NEW.tenant_id
                     AND 'ADMIN_CLINICA' = ANY (m.roles)
                     AND m.active
                     AND m.id <> NEW.id) THEN
            RAISE EXCEPTION 'the clinic already has an administrator or a pending invitation of one'
                USING ERRCODE = 'unique_violation', CONSTRAINT = 'clinic_first_admin';
        END IF;
    ELSIF EXISTS (SELECT 1
                  FROM public.clinic_membership m
                  WHERE m.tenant_id = NEW.tenant_id
                    AND 'ADMIN_CLINICA' = ANY (m.roles)
                    AND m.active
                    AND m.accepted_at IS NOT NULL) THEN
        RAISE EXCEPTION 'the clinic has an administrator: its invitations are its own'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END;
$$;

-- V013's trigger fires on UPDATE OF active: the platform's new UPDATE (roles) has to go through the guard too.
DROP TRIGGER platform_first_admin ON clinic_membership;
CREATE TRIGGER platform_first_admin
    BEFORE INSERT OR UPDATE OF active, roles
    ON clinic_membership
    FOR EACH ROW
EXECUTE FUNCTION guard_platform_first_admin();

-- 5. The audit log.

-- No string in details but a code (an AuditSubtype, a ClinicRole…) or a UUID, and no key but a Java identifier (the
-- names of AuditDetails' components). The application cannot write details at all; this holds the platform
-- (AuditDetails only ever writes those, AuditDetailsTests) and the trigger below to it. It does not stop every text:
-- a word in capitals passes for a code. Every entry written so far satisfies it: the platform's only hold a subtype.
ALTER TABLE audit_log
    ADD CONSTRAINT audit_log_details_codes_check CHECK (
        details IS NULL
            OR (NOT jsonb_path_exists(details,
                                      'strict $.** ? (@.type() == "string" && !(@ like_regex "^([A-Z][A-Z_]{0,39}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$"))')
            AND NOT jsonb_path_exists(details,
                                      'strict $.** ? (@.type() == "object").keyvalue() ? (!(@.key like_regex "^[a-z][A-Za-z0-9]{0,39}$"))'))
        );

-- A change of a membership's roles by the application, recorded by the database: the clinic and both sets of roles
-- come from the row, the user from app.user_id (TenantAwareJpaDialect), so the application cannot describe a change it
-- did not make. The application writes no entry of its own for that update (@RecordedByDatabase on
-- ClinicMembership.roles, AuditChangeListener).
-- Only the application's: the platform records its invitations itself (FIRST_ADMIN_INVITED), and the owner is not a
-- user. A change by the application without a user is refused rather than left unrecorded. SECURITY DEFINER, as the
-- owner, because the application may not write details; the owner is subject to Row Level Security too, so the entry
-- is only written under the transaction's clinic, which is the row's. The id is a UUID v7 like the application's.
CREATE FUNCTION audit_clinic_membership_roles()
    RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = pg_catalog, pg_temp
AS
$$
DECLARE
    v_actor uuid := NULLIF(current_setting('app.user_id', true), '')::uuid;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'the roles of a membership are changed by a user (app.user_id)'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    INSERT INTO public.audit_log (id, tenant_id, actor_type, actor_id, action, entity_type, entity_id, outcome,
                                  details)
    VALUES (uuidv7(), NEW.tenant_id, 'USER', v_actor, 'UPDATE', 'CLINIC_MEMBERSHIP', NEW.id, 'SUCCESS',
            jsonb_build_object('subtype', 'CLINIC_MEMBERSHIP_ROLES_CHANGED',
                               'before', to_jsonb(OLD.roles),
                               'after', to_jsonb(NEW.roles)));
    RETURN NULL;
END;
$$;
ALTER FUNCTION audit_clinic_membership_roles() OWNER TO dentasoft_owner;
-- V001 already keeps new functions from PUBLIC; said again because this one runs as the owner. A trigger needs no
-- EXECUTE from whoever fires it.
REVOKE EXECUTE ON FUNCTION audit_clinic_membership_roles() FROM PUBLIC;

CREATE TRIGGER clinic_membership_roles_audit
    AFTER UPDATE OF roles
    ON clinic_membership
    FOR EACH ROW
    WHEN (OLD.roles IS DISTINCT FROM NEW.roles AND current_user = 'dentasoft_app')
EXECUTE FUNCTION audit_clinic_membership_roles();
