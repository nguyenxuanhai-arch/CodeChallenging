ALTER TABLE judging_attempt ADD COLUMN result_operation_id uuid UNIQUE;
ALTER TABLE judging_attempt ADD COLUMN result_fingerprint text;
ALTER TABLE judging_attempt ADD CONSTRAINT attempt_result_identity
    CHECK ((result_operation_id IS NULL) = (result_fingerprint IS NULL));

-- A technical failure remains visible on its run, never as an effective result.
CREATE FUNCTION check_effective_run() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM judging_run WHERE judging_run_id = NEW.judging_run_id
                   AND receipt_id = NEW.receipt_id AND state = 'FINISHED' AND raw_score IS NOT NULL) THEN
        RAISE EXCEPTION 'Expected a scored run';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER effective_run_before_insert BEFORE INSERT ON submission_result_version
    FOR EACH ROW EXECUTE FUNCTION check_effective_run();

CREATE TABLE lab_score_operation (
    lab_id text NOT NULL,
    operation_id uuid NOT NULL,
    affected_receipt_ids jsonb NOT NULL,
    fingerprint text NOT NULL,
    state text NOT NULL CHECK (state IN ('REGISTERING','PENDING','APPLIED','CANCELED_FINAL')),
    source_seq bigint,
    PRIMARY KEY(lab_id,operation_id),
    CHECK (state <> 'APPLIED' OR source_seq IS NOT NULL)
);
CREATE INDEX applied_change ON submission_result_version(operation_id, receipt_id);
