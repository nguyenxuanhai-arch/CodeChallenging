CREATE TABLE mail_queue (
 user_id uuid PRIMARY KEY REFERENCES account,
 purpose text NOT NULL CHECK(purpose IN ('VERIFY','RESET')),
 ready_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX pending_mail ON mail_queue(ready_at);
CREATE INDEX pending_profiles ON profile_outbox(created_at) WHERE delivered_at IS NULL;
CREATE INDEX expired_flows ON oauth_flow(expires_at);
CREATE FUNCTION invalidate_on_state_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 NEW.auth_revision := OLD.auth_revision + 1;
 RETURN NEW;
END $$;
CREATE TRIGGER invalidate_sessions BEFORE UPDATE OF state ON account
 FOR EACH ROW WHEN (OLD.state IS DISTINCT FROM NEW.state) EXECUTE FUNCTION invalidate_on_state_change();
