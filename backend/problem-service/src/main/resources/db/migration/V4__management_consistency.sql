-- Keep V3 snapshots intact. No executable artifact can be inferred for legacy profiles.
ALTER TABLE comparator_version ADD COLUMN comparator_key text,
    ADD COLUMN version_no bigint, ADD COLUMN implementation_ref text;
ALTER TABLE comparator_version DISABLE TRIGGER freeze_comparator;
WITH numbered AS (
    SELECT comparator_version_id, row_number() OVER (
        PARTITION BY mode ORDER BY created_at, comparator_version_id) AS n
    FROM comparator_version
)
UPDATE comparator_version c SET comparator_key = mode, version_no = n,
    implementation_ref = 'legacy-unrecorded' FROM numbered
WHERE numbered.comparator_version_id = c.comparator_version_id;
ALTER TABLE comparator_version ENABLE TRIGGER freeze_comparator;
ALTER TABLE comparator_version ALTER COLUMN comparator_key SET NOT NULL,
    ALTER COLUMN version_no SET NOT NULL, ALTER COLUMN implementation_ref SET NOT NULL,
    ADD UNIQUE(comparator_key, version_no), ADD CHECK (version_no > 0);

CREATE SEQUENCE comparator_number;
SELECT setval('comparator_number',coalesce(max(version_no),1)) FROM comparator_version;

ALTER TABLE version_control DROP CONSTRAINT version_control_state_check;
ALTER TABLE version_control ADD CHECK (state IN ('DRAFT','PUBLISHED','HIDDEN','ARCHIVED','CANCELLED'));
CREATE TABLE verification_evidence (
    test_suite_version_id catalog_id PRIMARY KEY REFERENCES test_suite_version,
    runtime_version_id catalog_id NOT NULL
);
CREATE TRIGGER freeze_evidence BEFORE UPDATE OR DELETE ON verification_evidence
    FOR EACH ROW EXECUTE FUNCTION protect_test_snapshot();
-- Preserve existing CC-64 samples which have no suite in V3.
ALTER TABLE public_example ADD CONSTRAINT sample_suite_fk
    FOREIGN KEY (problem_version_id,test_suite_version_id)
    REFERENCES test_suite_version(problem_version_id,test_suite_version_id) NOT VALID;

CREATE TABLE verification_claim (
    actor uuid NOT NULL,
    operation text NOT NULL,
    request_key text NOT NULL,
    owner_id uuid NOT NULL,
    expires_at timestamptz NOT NULL,
    PRIMARY KEY(actor,operation,request_key)
);
CREATE INDEX replay_age ON management_request(created_at);

-- Provisioning is restricted to the DB owner. Auth controls live system roles separately.
CREATE FUNCTION set_problem_editor(p_actor uuid, p_problem catalog_id, p_user uuid,
    p_access boolean, p_tests boolean, p_publish boolean, p_reason varchar)
RETURNS void LANGUAGE plpgsql SECURITY INVOKER
SET search_path TO pg_catalog, "${flyway:defaultSchema}", pg_temp AS $$
BEGIN
    IF p_reason IS NULL OR length(trim(p_reason)) NOT BETWEEN 1 AND 500
       OR p_actor IS NULL OR p_user IS NULL OR p_access IS NULL THEN
        RAISE EXCEPTION 'Missing grant context';
    END IF;
    IF p_access THEN
        INSERT INTO problem_editor VALUES(p_problem,p_user,p_tests,p_publish)
        ON CONFLICT(problem_id,user_id) DO UPDATE
            SET manage_tests=excluded.manage_tests,can_publish=excluded.can_publish;
    ELSE
        DELETE FROM problem_editor WHERE problem_id=p_problem AND user_id=p_user;
    END IF;
    INSERT INTO management_audit(actor,operation,resource,reason,allowed)
    VALUES (p_actor::text,CASE WHEN p_access THEN 'grant' ELSE 'revoke' END,
        p_problem||'/'||p_user::text,p_reason,true);
END $$;
REVOKE ALL ON FUNCTION set_problem_editor(uuid,catalog_id,uuid,boolean,boolean,boolean,varchar) FROM PUBLIC;
