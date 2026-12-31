CREATE TABLE rejudge_decision (
    actor_id uuid NOT NULL,
    request_key text NOT NULL,
    batch_id uuid NOT NULL UNIQUE REFERENCES rejudge_batch,
    fingerprint text NOT NULL,
    reason varchar(500) NOT NULL,
    PRIMARY KEY (actor_id, request_key)
);
