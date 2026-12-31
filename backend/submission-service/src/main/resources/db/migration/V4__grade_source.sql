ALTER TABLE rejudge_batch ADD COLUMN source_config_id text REFERENCES judging_config_version;
CREATE INDEX active_config_runs ON judging_run(config_id,receipt_id);

CREATE TABLE grade_snapshot (
    snapshot_id uuid PRIMARY KEY,
    lab_id text NOT NULL,
    source_seq bigint NOT NULL,
    expires_at timestamptz NOT NULL,
    UNIQUE(lab_id,source_seq)
);
CREATE INDEX grade_snapshot_expiry ON grade_snapshot(expires_at);
CREATE TABLE grade_snapshot_row (
    snapshot_id uuid NOT NULL REFERENCES grade_snapshot ON DELETE CASCADE,
    receipt_seq bigint NOT NULL,
    receipt_id uuid NOT NULL,
    user_id uuid NOT NULL,
    lab_item_id text NOT NULL,
    received_at timestamptz NOT NULL,
    eligible boolean NOT NULL,
    deadline_version_id text NOT NULL,
    judging_run_id uuid NOT NULL,
    config_id text NOT NULL,
    result_version integer,
    operation_id uuid,
    state text NOT NULL,
    verdict text,
    raw_score numeric,
    numerator numeric,
    denominator integer,
    PRIMARY KEY(snapshot_id,receipt_seq),
    UNIQUE(snapshot_id,receipt_id)
);
