CREATE TABLE judging_delivery (
    event_id text PRIMARY KEY,
    fingerprint text NOT NULL,
    run_id text NOT NULL,
    receipt_id text NOT NULL,
    config_id text NOT NULL,
    worker_id text NOT NULL,
    claim_id uuid NOT NULL UNIQUE,
    state text NOT NULL CHECK (state IN ('PENDING','CLAIMED','DISMISSED','QUARANTINED','HANDED_OFF')),
    lease jsonb,
    failures integer NOT NULL DEFAULT 0,
    due timestamptz NOT NULL DEFAULT clock_timestamp(),
    token uuid
);
CREATE INDEX pending_claims ON judging_delivery(worker_id, due) WHERE state='PENDING';
CREATE TABLE judging_quarantine (
    quarantine_id uuid PRIMARY KEY,
    event_id text,
    fingerprint text NOT NULL,
    reason text NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    published_at timestamptz,
    due timestamptz NOT NULL DEFAULT clock_timestamp(),
    failures integer NOT NULL DEFAULT 0,
    UNIQUE(fingerprint, reason)
);
