CREATE TABLE judging_worker_result (
    attempt_id uuid NOT NULL,
    lease_generation bigint NOT NULL CHECK (lease_generation > 0),
    worker_id text NOT NULL,
    result jsonb,
    delivered_at timestamptz,
    PRIMARY KEY (attempt_id, lease_generation)
);
