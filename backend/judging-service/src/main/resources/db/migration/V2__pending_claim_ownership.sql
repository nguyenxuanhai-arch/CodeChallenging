-- Only unconfirmed deliveries can move to another worker.
ALTER TABLE judging_delivery ADD COLUMN owner_until timestamptz NOT NULL DEFAULT '-infinity';
CREATE INDEX pending_takeover ON judging_delivery(due, owner_until) WHERE state='PENDING';
