ALTER TABLE profile_outbox
    ADD COLUMN source_trace_id varchar(32),
    ADD COLUMN request_id varchar(36);
