-- Inputs are versioned by inserting new rows. A completed run is never rescored in place.
CREATE FUNCTION reject_submission_rewrite() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Immutable submission version' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER freeze_source BEFORE UPDATE ON code_snapshot
    FOR EACH ROW WHEN (OLD IS DISTINCT FROM NEW) EXECUTE FUNCTION reject_submission_rewrite();
CREATE TRIGGER freeze_configuration BEFORE UPDATE ON judging_config_version
    FOR EACH ROW WHEN (OLD IS DISTINCT FROM NEW) EXECUTE FUNCTION reject_submission_rewrite();
CREATE TRIGGER freeze_technical_result BEFORE UPDATE ON judging_run
    FOR EACH ROW WHEN (OLD.finalized_at IS NOT NULL AND OLD IS DISTINCT FROM NEW)
    EXECUTE FUNCTION reject_submission_rewrite();
CREATE TRIGGER freeze_receipt_inputs BEFORE UPDATE OF user_id, code_snapshot_id, problem_id,
    problem_version_id, initial_config_id, admission_id, lab_id, lab_item_id, context_snapshot ON submission_receipt
    FOR EACH ROW WHEN (OLD IS DISTINCT FROM NEW) EXECUTE FUNCTION reject_submission_rewrite();
