ALTER TABLE auth_session ADD COLUMN reauthenticated_at timestamptz;
ALTER TABLE oauth_flow ADD COLUMN previous_verifier text;
