CREATE TABLE attempt_claim_request (
    claim_id text PRIMARY KEY,
    worker_id text NOT NULL,
    request_key text NOT NULL,
    judging_run_id uuid NOT NULL REFERENCES judging_run,
    fingerprint text NOT NULL,
    UNIQUE(worker_id, request_key)
);

-- Never hydrate a historical snapshot from a newer suite.
CREATE VIEW judging_reconciliation AS
SELECT r.judging_run_id, r.config_id, r.receipt_id, 'MISSING_TEST_MANIFEST'::text AS reason
FROM judging_run r JOIN judging_config_version c USING(config_id)
WHERE r.state='QUEUED' AND (
    jsonb_typeof(c.config #> '{execution,testCaseIds}') IS DISTINCT FROM 'array'
    OR jsonb_typeof(c.config #> '{execution,mandatoryTestCaseIds}') IS DISTINCT FROM 'array'
    OR c.config #> '{execution,testCaseIds}' = '[]'::jsonb
    OR c.config #> '{execution,mandatoryTestCaseIds}' = '[]'::jsonb
);
