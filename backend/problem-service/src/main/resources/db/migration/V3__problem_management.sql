ALTER TABLE problem DROP CONSTRAINT problem_state_check;
ALTER TABLE problem ADD CHECK (state IN ('DRAFT','PUBLISHED','HIDDEN','ARCHIVED'));

CREATE TABLE problem_editor (
    problem_id catalog_id REFERENCES problem,
    user_id uuid NOT NULL,
    manage_tests boolean NOT NULL DEFAULT false,
    can_publish boolean NOT NULL DEFAULT false,
    PRIMARY KEY (problem_id,user_id)
);

CREATE TABLE comparator_version (
    comparator_version_id uuid PRIMARY KEY,
    mode text NOT NULL CHECK (mode IN ('TOKEN','EXACT','NUMERIC')),
    options jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE version_control (
    problem_version_id catalog_id PRIMARY KEY REFERENCES problem_version,
    problem_id catalog_id NOT NULL,
    state text NOT NULL CHECK (state IN ('DRAFT','PUBLISHED','HIDDEN','ARCHIVED')),
    revision bigint NOT NULL DEFAULT 1,
    content_revision bigint NOT NULL DEFAULT 1,
    comparator_version_id uuid NOT NULL REFERENCES comparator_version,
    reference_solution_ref catalog_id,
    active_suite catalog_id,
    FOREIGN KEY (problem_id,problem_version_id) REFERENCES problem_version(problem_id,problem_version_id)
);
-- Legacy catalog rows have no recorded grading configuration. Never infer a verified suite.
INSERT INTO comparator_version VALUES ('00000000-0000-0000-0000-000000000000','TOKEN','{}',now());
INSERT INTO version_control(problem_version_id,problem_id,state,comparator_version_id)
SELECT v.problem_version_id,p.problem_id,
    CASE WHEN v.published_at IS NULL THEN 'DRAFT'
         WHEN p.current_version_id=v.problem_version_id THEN p.state ELSE 'PUBLISHED' END,
    '00000000-0000-0000-0000-000000000000'
FROM problem p JOIN problem_version v USING(problem_id);
CREATE UNIQUE INDEX single_draft ON version_control(problem_id) WHERE state='DRAFT';

CREATE TABLE test_suite_version (
    test_suite_version_id catalog_id PRIMARY KEY,
    problem_version_id catalog_id NOT NULL REFERENCES version_control,
    content_revision bigint NOT NULL,
    suite_no integer NOT NULL CHECK (suite_no > 0),
    comparator_version_id uuid NOT NULL REFERENCES comparator_version,
    state text NOT NULL CHECK (state IN ('DRAFT','VERIFIED','PUBLISHED')),
    created_by uuid NOT NULL,
    change_reason varchar(500) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    sealed_at timestamptz,
    verification_ref catalog_id,
    CHECK ((state='DRAFT') = (sealed_at IS NULL)),
    CHECK (state='DRAFT' OR verification_ref IS NOT NULL),
    UNIQUE(problem_version_id,suite_no),
    UNIQUE(problem_version_id,test_suite_version_id)
);
ALTER TABLE version_control ADD FOREIGN KEY (problem_version_id,active_suite)
    REFERENCES test_suite_version(problem_version_id,test_suite_version_id);

CREATE TABLE test_content (
    content_id uuid PRIMARY KEY,
    body text NOT NULL CHECK (octet_length(body)<=1048576)
);
CREATE TABLE test_case (
    test_case_id uuid PRIMARY KEY,
    test_suite_version_id catalog_id NOT NULL REFERENCES test_suite_version,
    ordinal integer NOT NULL CHECK (ordinal BETWEEN 1 AND 100),
    visibility text NOT NULL CHECK (visibility IN ('SAMPLE','HIDDEN')),
    input_ref uuid NOT NULL REFERENCES test_content,
    expected_output_ref uuid NOT NULL REFERENCES test_content,
    mandatory boolean NOT NULL,
    group_key catalog_id,
    weight text,
    UNIQUE (test_suite_version_id,ordinal)
);

CREATE TABLE management_audit (
    event_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor text NOT NULL,
    operation text NOT NULL,
    resource text NOT NULL,
    reason varchar(500),
    allowed boolean NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE management_request (
    actor uuid NOT NULL,
    operation text NOT NULL,
    request_key text NOT NULL,
    digest text NOT NULL,
    result jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(actor,operation,request_key)
);

CREATE FUNCTION protect_test_snapshot() RETURNS trigger LANGUAGE plpgsql
SET search_path TO pg_catalog, "${flyway:defaultSchema}", pg_temp AS $$
BEGIN
    IF TG_TABLE_NAME='test_case' AND TG_OP='INSERT' THEN
        PERFORM 1 FROM test_suite_version WHERE test_suite_version_id=NEW.test_suite_version_id
            AND state='DRAFT' FOR UPDATE;
        IF FOUND THEN RETURN NEW; END IF;
    END IF;
    IF TG_TABLE_NAME='test_suite_version' AND TG_OP='UPDATE' THEN
        IF (to_jsonb(NEW)-ARRAY['state','sealed_at','verification_ref']) =
           (to_jsonb(OLD)-ARRAY['state','sealed_at','verification_ref'])
           AND ((OLD.state='DRAFT' AND NEW.state='VERIFIED') OR
                (OLD.state='VERIFIED' AND NEW.state='PUBLISHED' AND NEW.sealed_at=OLD.sealed_at
                 AND NEW.verification_ref=OLD.verification_ref)) THEN RETURN NEW; END IF;
    END IF;
    IF TG_OP='DELETE' AND TG_TABLE_NAME='test_suite_version' THEN
        IF OLD.state='DRAFT' THEN RETURN OLD; END IF;
    END IF;
    IF TG_OP='DELETE' AND TG_TABLE_NAME='test_case' THEN
        PERFORM 1 FROM test_suite_version WHERE test_suite_version_id=OLD.test_suite_version_id
            AND state='DRAFT' FOR UPDATE;
        IF FOUND THEN RETURN OLD; END IF;
    END IF;
    RAISE EXCEPTION 'Immutable grading snapshot';
END $$;
CREATE TRIGGER freeze_case BEFORE INSERT OR UPDATE OR DELETE ON test_case
    FOR EACH ROW EXECUTE FUNCTION protect_test_snapshot();
CREATE TRIGGER freeze_content BEFORE UPDATE ON test_content
    FOR EACH ROW EXECUTE FUNCTION protect_test_snapshot();
CREATE TRIGGER freeze_comparator BEFORE UPDATE OR DELETE ON comparator_version
    FOR EACH ROW EXECUTE FUNCTION protect_test_snapshot();
CREATE TRIGGER freeze_suite BEFORE UPDATE OR DELETE ON test_suite_version
    FOR EACH ROW EXECUTE FUNCTION protect_test_snapshot();
