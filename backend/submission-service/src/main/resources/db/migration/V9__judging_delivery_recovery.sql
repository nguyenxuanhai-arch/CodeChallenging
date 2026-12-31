ALTER TABLE judging_run ADD COLUMN delivery_failure_code text;

-- The caller holds the run lock. Only an initial Lab run affects the grade source.
CREATE FUNCTION finalize_delivery_error(p_run uuid, reason text) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    finished judging_run;
    lab text;
    operation uuid;
    seq bigint;
BEGIN
    UPDATE judging_run SET state='SYSTEM_ERROR',technical_verdict='SYSTEM_ERROR',
        finalized_at=clock_timestamp(),retry_at=NULL,delivery_failure_code=reason
    WHERE judging_run_id=p_run AND state IN ('QUEUED','RUNNING') AND selected_attempt_id IS NULL
    RETURNING * INTO finished;
    IF NOT FOUND OR finished.rejudge_batch_id IS NOT NULL OR finished.run_no<>1 THEN RETURN; END IF;

    SELECT p.lab_id,q.operation_id INTO STRICT lab,operation
    FROM submission_receipt p JOIN submission_request q USING(receipt_id)
    WHERE p.receipt_id=finished.receipt_id;
    IF lab IS NULL THEN RETURN; END IF;

    INSERT INTO lab_source VALUES (lab,1) ON CONFLICT(lab_id)
    DO UPDATE SET source_seq=lab_source.source_seq+1 RETURNING source_seq INTO seq;
    INSERT INTO submission_outbox(event_id,event_type,operation_id,receipt_id,judging_run_id,source_seq)
    VALUES (gen_random_uuid(),'LabGradeSourceChanged',operation,finished.receipt_id,p_run,seq);
END;
$$;

-- Preserve historical snapshots. A replacement requires an explicit rejudge.
DO $$
DECLARE
    legacy record;
BEGIN
    FOR legacy IN
        SELECT r.judging_run_id,m.reason FROM judging_run r
        JOIN judging_reconciliation m USING(judging_run_id)
        WHERE r.run_no=1 AND r.rejudge_batch_id IS NULL AND r.selected_attempt_id IS NULL
          AND NOT EXISTS (SELECT FROM judging_attempt a WHERE a.judging_run_id=r.judging_run_id AND a.state='RUNNING')
          AND NOT EXISTS (SELECT FROM submission_result_version v WHERE v.receipt_id=r.receipt_id)
        ORDER BY r.judging_run_id FOR UPDATE OF r
    LOOP
        PERFORM finalize_delivery_error(legacy.judging_run_id,legacy.reason);
    END LOOP;
END;
$$;

-- Keep V7 locking and retry scheduling. Finalize and notify in the same transaction.
CREATE OR REPLACE FUNCTION recover_expired(p_attempt uuid, failure text DEFAULT NULL) RETURNS boolean LANGUAGE plpgsql AS $$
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
        PERFORM finalize_delivery_error(expired.judging_run_id, coalesce(failure,'LEASE_EXPIRED'));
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
