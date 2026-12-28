-- Legacy verification jobs have no browser binding. Pending users must register again.
DELETE FROM mail_queue WHERE purpose = 'VERIFY';
DELETE FROM proof WHERE purpose = 'VERIFY';
DELETE FROM auth_credential c USING account a WHERE c.user_id = a.user_id AND a.state = 'PENDING';

CREATE TABLE pending_registration (
    browser_verifier text PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES account,
    password_hash text NOT NULL,
    proof_verifier text UNIQUE,
    ready_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz NOT NULL DEFAULT clock_timestamp() + interval '15 minutes'
);
CREATE INDEX registration_owner ON pending_registration(user_id);
CREATE INDEX registration_mail ON pending_registration(ready_at) WHERE proof_verifier IS NULL;
CREATE INDEX registration_expiry ON pending_registration(expires_at);
