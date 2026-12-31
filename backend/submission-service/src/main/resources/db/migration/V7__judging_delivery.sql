ALTER TABLE submission_outbox
    DROP CONSTRAINT submission_outbox_event_type_judging_run_id_key,
    ADD COLUMN dispatch_no integer NOT NULL DEFAULT 1 CHECK (dispatch_no BETWEEN 1 AND 3),
    ADD COLUMN delivery_token uuid,
    ADD COLUMN delivery_due timestamptz NOT NULL DEFAULT clock_timestamp(),
    ADD COLUMN delivery_failures integer NOT NULL DEFAULT 0 CHECK (delivery_failures BETWEEN 0 AND 6),
    ADD CHECK (event_type = 'JudgingRunRequested' OR dispatch_no = 1),
    ADD UNIQUE (event_type, judging_run_id, dispatch_no);
CREATE INDEX judging_delivery_due ON submission_outbox(delivery_due,created_at)
    WHERE event_type='JudgingRunRequested' AND published_at IS NULL AND delivery_failures <= 5;
CREATE UNIQUE INDEX one_active_attempt ON judging_attempt(judging_run_id) WHERE state='RUNNING';

ALTER TABLE judging_attempt ADD COLUMN failure_code text, ADD COLUMN restricted_diagnostic_ref text;
CREATE TABLE attempt_delivery (
    operation_id text PRIMARY KEY,
    attempt_id uuid UNIQUE NOT NULL REFERENCES judging_attempt,
    fingerprint text NOT NULL,
    effect text NOT NULL
);
-- Call only with an authenticated worker and a server-computed D23 execution budget.
ALTER TABLE judging_attempt ADD COLUMN claim_id text UNIQUE;
ALTER TABLE judging_run ADD COLUMN retry_at timestamptz;
CREATE INDEX expired_attempts ON judging_attempt(expires_at) WHERE state='RUNNING';

CREATE FUNCTION claim_attempt(p_run uuid, p_claim text, p_worker text, p_budget integer)
RETURNS judging_attempt LANGUAGE plpgsql AS $$
DECLARE
    current_run judging_run;
    previous judging_attempt;
    claimed judging_attempt;
BEGIN
    IF p_claim IS NULL OR p_worker IS NULL OR trim(p_worker) = '' OR p_budget IS NULL OR p_budget <= 0 THEN
        RAISE EXCEPTION 'INVALID_CLAIM';
    END IF;
    SELECT * INTO current_run FROM judging_run WHERE judging_run_id=p_run FOR UPDATE;
    IF NOT FOUND THEN RETURN NULL; END IF;
    SELECT * INTO claimed FROM judging_attempt WHERE claim_id=p_claim;
    IF FOUND THEN
        IF claimed.worker_id <> p_worker OR claimed.judging_run_id <> p_run THEN
            RETURN NULL;
        END IF;
        RETURN claimed;
    END IF;
    IF current_run.state <> 'QUEUED' OR current_run.retry_at > clock_timestamp() THEN RETURN NULL; END IF;
    IF current_run.rejudge_batch_id IS NOT NULL AND NOT EXISTS (
        SELECT FROM rejudge_batch WHERE batch_id=current_run.rejudge_batch_id AND state='RUNNING'
    ) THEN RETURN NULL; END IF;
    SELECT * INTO previous FROM judging_attempt WHERE judging_run_id=p_run ORDER BY attempt_no DESC LIMIT 1;
    IF previous.attempt_no >= 3 THEN RETURN NULL; END IF;
    INSERT INTO judging_attempt(attempt_id,judging_run_id,attempt_no,lease_generation,expires_at,worker_id,state,claim_id)
    VALUES (gen_random_uuid(),p_run,coalesce(previous.attempt_no,0)+1,coalesce(previous.lease_generation,0)+1,
        clock_timestamp()+make_interval(secs=>p_budget+30),p_worker,'RUNNING',p_claim) RETURNING * INTO claimed;
    UPDATE judging_run SET state='RUNNING',retry_at=NULL WHERE judging_run_id=p_run;
    RETURN claimed;
END;
$$;

-- Match Results.finish lock order. A skipped row will be reconsidered on the next scan.
CREATE FUNCTION recover_expired(p_attempt uuid, failure text DEFAULT NULL) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE
    expired judging_attempt;
    active_run judging_run;
    due timestamptz;
BEGIN
    SELECT * INTO expired FROM judging_attempt WHERE attempt_id=p_attempt AND state='RUNNING'
        AND ((failure IS NULL AND expires_at<=clock_timestamp()) OR (failure IS NOT NULL AND expires_at>clock_timestamp())) FOR UPDATE SKIP LOCKED;
    IF NOT FOUND THEN RETURN false; END IF;
    IF EXISTS (SELECT FROM judging_run WHERE judging_run_id=expired.judging_run_id AND rejudge_batch_id IS NOT NULL)
        AND NOT EXISTS (SELECT FROM judging_run r JOIN rejudge_batch b ON b.batch_id=r.rejudge_batch_id
            WHERE r.judging_run_id=expired.judging_run_id AND b.state='RUNNING' FOR SHARE OF b SKIP LOCKED)
        THEN RETURN false; END IF;
    SELECT * INTO active_run FROM judging_run WHERE judging_run_id=expired.judging_run_id
        AND state='RUNNING' AND selected_attempt_id IS NULL FOR UPDATE SKIP LOCKED;
    IF NOT FOUND THEN RETURN false; END IF;
    UPDATE judging_attempt SET state=CASE WHEN failure IS NULL THEN 'EXPIRED' ELSE 'SYSTEM_ERROR' END, failure_code=coalesce(failure,'LEASE_EXPIRED') WHERE attempt_id=p_attempt;
    IF expired.attempt_no>=3 THEN
        UPDATE judging_run SET state='SYSTEM_ERROR',technical_verdict='SYSTEM_ERROR',finalized_at=clock_timestamp()
            WHERE judging_run_id=expired.judging_run_id;
    ELSE
        due := clock_timestamp() + CASE WHEN expired.attempt_no=1 THEN interval '5 seconds' ELSE interval '30 seconds' END;
        UPDATE judging_run SET state='QUEUED',retry_at=due WHERE judging_run_id=expired.judging_run_id;
        INSERT INTO submission_outbox(event_id,event_type,operation_id,receipt_id,judging_run_id,dispatch_no,delivery_due)
        SELECT gen_random_uuid(),event_type,operation_id,receipt_id,judging_run_id,expired.attempt_no+1,due
        FROM submission_outbox WHERE judging_run_id=expired.judging_run_id AND event_type='JudgingRunRequested'
            AND dispatch_no=1;
        IF NOT FOUND THEN RAISE EXCEPTION 'MISSING_DISPATCH'; END IF;
    END IF;
    RETURN true;
END;
$$;
