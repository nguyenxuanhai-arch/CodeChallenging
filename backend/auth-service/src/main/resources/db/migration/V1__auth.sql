CREATE TABLE account (
 user_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 email_key varchar(254), state text NOT NULL CHECK (state IN ('PENDING','ACTIVE','LOCKED','CLOSED')),
 created_at timestamptz NOT NULL DEFAULT now(), email_verified_at timestamptz, closed_at timestamptz,
 auth_revision bigint NOT NULL DEFAULT 1
);
CREATE UNIQUE INDEX email_in_use ON account(lower(email_key)) WHERE closed_at IS NULL;
CREATE TABLE auth_identity (
 identity_id uuid PRIMARY KEY DEFAULT gen_random_uuid(), user_id uuid NOT NULL REFERENCES account,
 provider text NOT NULL CHECK(provider IN ('EMAIL','GOOGLE','GITHUB')), provider_subject text NOT NULL,
 linked_at timestamptz NOT NULL DEFAULT now(), revoked_at timestamptz
);
CREATE UNIQUE INDEX subject_owner ON auth_identity(provider,provider_subject) WHERE revoked_at IS NULL;
CREATE UNIQUE INDEX identity_owner ON auth_identity(user_id,provider) WHERE revoked_at IS NULL;
CREATE TABLE auth_credential (
 user_id uuid PRIMARY KEY REFERENCES account, password_hash text NOT NULL, changed_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE account_role (
 role_grant_id uuid PRIMARY KEY DEFAULT gen_random_uuid(), user_id uuid NOT NULL REFERENCES account,
 system_role text NOT NULL, granted_by uuid NOT NULL REFERENCES account, granted_at timestamptz NOT NULL DEFAULT now(),
 revoked_at timestamptz
);
CREATE UNIQUE INDEX live_role ON account_role(user_id,system_role) WHERE revoked_at IS NULL;
CREATE FUNCTION bump_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP <> 'INSERT' THEN
  UPDATE account SET auth_revision=auth_revision+1 WHERE user_id=OLD.user_id;
 END IF;
 IF TG_OP = 'INSERT' OR (TG_OP='UPDATE' AND NEW.user_id<>OLD.user_id) THEN
  UPDATE account SET auth_revision=auth_revision+1 WHERE user_id=NEW.user_id;
 END IF;
 RETURN NULL;
END $$;
CREATE TRIGGER grant_revision AFTER INSERT OR UPDATE OR DELETE ON account_role FOR EACH ROW EXECUTE FUNCTION bump_revision();
CREATE TABLE auth_session (
 session_id uuid PRIMARY KEY, user_id uuid NOT NULL REFERENCES account, auth_revision bigint NOT NULL,
 access_verifier text NOT NULL UNIQUE, refresh_verifier text NOT NULL UNIQUE,
 issued_at timestamptz NOT NULL DEFAULT now(), access_until timestamptz NOT NULL, expires_at timestamptz NOT NULL,
 revoked_at timestamptz, CHECK (expires_at>issued_at)
);
CREATE INDEX owner_sessions ON auth_session(user_id,expires_at);
CREATE TABLE proof (
 verifier text PRIMARY KEY, user_id uuid NOT NULL REFERENCES account, purpose text NOT NULL,
 expires_at timestamptz NOT NULL, UNIQUE(user_id,purpose)
);
CREATE TABLE oauth_flow (
 state_hash text PRIMARY KEY, browser_hash text NOT NULL, provider text NOT NULL, session_id uuid REFERENCES auth_session,
 verifier text NOT NULL, nonce text NOT NULL, expires_at timestamptz NOT NULL
);
CREATE TABLE profile_outbox (
 user_id uuid PRIMARY KEY REFERENCES account, created_at timestamptz NOT NULL DEFAULT now(), delivered_at timestamptz
);
CREATE TABLE audit_event (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, actor uuid NOT NULL REFERENCES account,
 action text NOT NULL, target uuid NOT NULL, occurred_at timestamptz NOT NULL DEFAULT now()
);
