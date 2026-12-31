-- Integration overlay for CC-67 V1..V5. Promote only after the migration sequence is stable.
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
