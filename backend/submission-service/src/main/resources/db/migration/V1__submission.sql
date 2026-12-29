CREATE TABLE submission_request (
    operation_id uuid PRIMARY KEY,
    user_id uuid NOT NULL,
    request_key text NOT NULL,
    fingerprint text NOT NULL,
    receipt_id uuid UNIQUE NOT NULL,
    lab_item_id text,
    state text NOT NULL CHECK (state IN ('REGISTERING','PENDING','COMMITTED','CANCELED_FINAL')),
    admission jsonb,
    UNIQUE (user_id, request_key)
);

CREATE TABLE code_snapshot (
    code_snapshot_id uuid PRIMARY KEY,
    user_id uuid NOT NULL,
    problem_version_id text NOT NULL,
    language text NOT NULL CHECK (language IN ('C','CPP','JAVA','PYTHON')),
    code_payload text NOT NULL,
    captured_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (code_snapshot_id, user_id, problem_version_id)
);

CREATE TABLE judging_config_version (
    config_id text PRIMARY KEY,
    config jsonb NOT NULL
);

CREATE TABLE submission_receipt (
    receipt_id uuid PRIMARY KEY REFERENCES submission_request(receipt_id),
    receipt_seq bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    user_id uuid NOT NULL,
    code_snapshot_id uuid NOT NULL UNIQUE,
    problem_id text NOT NULL,
    problem_version_id text NOT NULL,
    initial_config_id text NOT NULL REFERENCES judging_config_version,
    admission_id text UNIQUE,
    lab_id text,
    lab_item_id text,
    context_snapshot jsonb NOT NULL,
    received_at timestamptz NOT NULL,
    eligible_for_grade boolean NOT NULL,
    FOREIGN KEY (code_snapshot_id,user_id,problem_version_id)
        REFERENCES code_snapshot(code_snapshot_id,user_id,problem_version_id),
    CHECK ((lab_id IS NULL AND lab_item_id IS NULL AND admission_id IS NULL AND NOT eligible_for_grade)
        OR (lab_id IS NOT NULL AND lab_item_id IS NOT NULL AND admission_id IS NOT NULL))
);
CREATE INDEX receipt_history ON submission_receipt(user_id,received_at DESC,receipt_seq DESC);
CREATE INDEX receipt_lab ON submission_receipt(lab_id,lab_item_id,user_id);

CREATE TABLE submission_cursor (
    cursor_id uuid PRIMARY KEY,
    user_id uuid NOT NULL,
    filter_hash text NOT NULL,
    received_at timestamptz NOT NULL,
    receipt_seq bigint NOT NULL,
    expires_at timestamptz NOT NULL DEFAULT (clock_timestamp() + interval '15 minutes')
);
CREATE INDEX submission_cursor_expiry ON submission_cursor(expires_at);

CREATE TABLE rejudge_batch (
    batch_id uuid PRIMARY KEY,
    created_by uuid NOT NULL,
    request_key text NOT NULL,
    fingerprint text NOT NULL,
    UNIQUE (created_by,request_key),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    change_reason text NOT NULL,
    target_config_id text NOT NULL REFERENCES judging_config_version,
    state text NOT NULL CHECK (state IN ('RUNNING','PREVIEW','APPLIED','CANCELED')),
    previewed_at timestamptz,
    decided_by uuid,
    decided_at timestamptz
);

CREATE TABLE judging_run (
    judging_run_id uuid PRIMARY KEY,
    receipt_id uuid NOT NULL REFERENCES submission_receipt,
    run_no integer NOT NULL CHECK (run_no > 0),
    rejudge_batch_id uuid REFERENCES rejudge_batch,
    base_version integer NOT NULL,
    config_id text NOT NULL REFERENCES judging_config_version,
    scoring_snapshot jsonb NOT NULL,
    state text NOT NULL DEFAULT 'QUEUED' CHECK (state IN ('QUEUED','RUNNING','FINISHED','SYSTEM_ERROR')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    finalized_at timestamptz,
    selected_attempt_id uuid,
    technical_verdict text CHECK (technical_verdict IN ('AC','WA','CE','RE','TLE','MLE','SYSTEM_ERROR')),
    raw_score numeric,
    passed_count integer,
    total_count integer,
    UNIQUE(receipt_id,run_no),
    UNIQUE(receipt_id,judging_run_id),
    UNIQUE(rejudge_batch_id,receipt_id),
    CHECK (technical_verdict IS DISTINCT FROM 'SYSTEM_ERROR' OR raw_score IS NULL)
);

CREATE TABLE judging_attempt (
    attempt_id uuid PRIMARY KEY,
    judging_run_id uuid NOT NULL REFERENCES judging_run,
    attempt_no integer NOT NULL,
    lease_generation bigint NOT NULL,
    expires_at timestamptz NOT NULL,
    worker_id text NOT NULL,
    state text NOT NULL,
    cpu_ms bigint,
    wall_ms bigint,
    peak_bytes bigint,
    public_diagnostic text,
    UNIQUE(judging_run_id,attempt_id),
    UNIQUE(judging_run_id,attempt_no),
    UNIQUE(judging_run_id,lease_generation)
);
ALTER TABLE judging_run ADD FOREIGN KEY (judging_run_id,selected_attempt_id)
    REFERENCES judging_attempt(judging_run_id,attempt_id);

CREATE TABLE judging_test_result (
    attempt_id uuid NOT NULL REFERENCES judging_attempt,
    test_case_id text NOT NULL,
    test_suite_version_id text NOT NULL,
    outcome text NOT NULL,
    cpu_ms bigint,
    wall_ms bigint,
    peak_bytes bigint,
    earned_score numeric,
    skip_reason text,
    PRIMARY KEY(attempt_id,test_case_id)
);
CREATE TABLE judging_group_result (
    judging_run_id uuid NOT NULL REFERENCES judging_run,
    ordinal integer NOT NULL,
    earned_score numeric NOT NULL CHECK (earned_score >= 0),
    passed boolean NOT NULL,
    PRIMARY KEY(judging_run_id,ordinal)
);

CREATE TABLE submission_result_version (
    receipt_id uuid NOT NULL,
    result_version_no integer NOT NULL CHECK (result_version_no > 0),
    judging_run_id uuid NOT NULL UNIQUE,
    operation_id uuid NOT NULL,
    applied_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    applied_by text NOT NULL,
    reason text NOT NULL,
    superseded_at timestamptz,
    PRIMARY KEY(receipt_id,result_version_no),
    FOREIGN KEY(receipt_id,judging_run_id) REFERENCES judging_run(receipt_id,judging_run_id)
);
CREATE UNIQUE INDEX effective_result ON submission_result_version(receipt_id)
    WHERE superseded_at IS NULL;

CREATE VIEW grade_source AS
SELECT p.lab_id,p.lab_item_id,p.user_id,p.receipt_id,p.received_at,p.receipt_seq,p.eligible_for_grade,
       p.context_snapshot->>'deadlineVersionId' AS deadline_version_id,
       v.result_version_no,r.judging_run_id,r.state,r.technical_verdict,r.raw_score,
       CASE WHEN r.scoring_snapshot->>'mode'='PARTIAL'
           THEN (r.scoring_snapshot->>'maximum')::numeric*r.passed_count ELSE r.raw_score END AS numerator,
       CASE WHEN r.scoring_snapshot->>'mode'='PARTIAL' THEN r.total_count ELSE 1 END AS denominator
FROM submission_receipt p
LEFT JOIN submission_result_version v ON v.receipt_id=p.receipt_id AND v.superseded_at IS NULL
JOIN judging_run r ON r.receipt_id=p.receipt_id AND
    (r.judging_run_id=v.judging_run_id OR (v.judging_run_id IS NULL AND r.run_no=1))
WHERE p.lab_id IS NOT NULL;

CREATE TABLE lab_source (
    lab_id text PRIMARY KEY,
    source_seq bigint NOT NULL
);
CREATE TABLE submission_outbox (
    event_id uuid PRIMARY KEY,
    event_type text NOT NULL,
    operation_id uuid NOT NULL,
    receipt_id uuid NOT NULL REFERENCES submission_receipt,
    judging_run_id uuid NOT NULL REFERENCES judging_run,
    result_version integer,
    source_seq bigint,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    published_at timestamptz,
    UNIQUE(event_type,judging_run_id)
);
CREATE INDEX pending_submission_events ON submission_outbox(created_at) WHERE published_at IS NULL;
