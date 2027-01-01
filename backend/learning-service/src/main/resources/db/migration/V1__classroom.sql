CREATE TABLE learning_class (
    class_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    title varchar(240) NOT NULL,
    term_ends_at timestamptz,
    state text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'ARCHIVED')),
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    revision_no bigint NOT NULL DEFAULT 1,
    archived_at timestamptz,
    archive_reason varchar(500),
    CHECK ((state = 'ARCHIVED') = (archived_at IS NOT NULL AND archive_reason IS NOT NULL))
);
CREATE INDEX class_owner ON learning_class(created_by, class_id);

CREATE TABLE class_membership (
    membership_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    class_id uuid NOT NULL REFERENCES learning_class,
    user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (class_id, user_id),
    UNIQUE (class_id, membership_id)
);
CREATE INDEX membership_by_user ON class_membership(user_id, class_id);

CREATE TABLE class_membership_revision (
    membership_revision_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    membership_id uuid NOT NULL REFERENCES class_membership,
    revision_no bigint NOT NULL,
    role text NOT NULL CHECK (role IN ('STUDENT', 'TEACHING_ASSISTANT')),
    state text NOT NULL CHECK (state IN ('ACTIVE', 'REMOVED', 'LEFT')),
    effective_at timestamptz NOT NULL DEFAULT now(),
    superseded_at timestamptz,
    changed_by uuid NOT NULL,
    reason varchar(500) NOT NULL,
    UNIQUE (membership_id, revision_no)
);
CREATE UNIQUE INDEX membership_current ON class_membership_revision(membership_id) WHERE superseded_at IS NULL;

CREATE TABLE class_invitation (
    invitation_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    class_id uuid NOT NULL REFERENCES learning_class,
    code_verifier char(64) NOT NULL UNIQUE,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    used_count integer NOT NULL DEFAULT 0,
    CHECK (used_count >= 0)
);
CREATE INDEX class_invitation_expiry ON class_invitation(class_id, expires_at);

CREATE TABLE class_group (
    group_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    class_id uuid NOT NULL REFERENCES learning_class,
    name varchar(120) NOT NULL,
    state text NOT NULL DEFAULT 'ACTIVE' CHECK (state = 'ACTIVE'),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (class_id, name),
    UNIQUE (class_id, group_id)
);

CREATE TABLE group_assignment (
    assignment_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    class_id uuid NOT NULL,
    group_id uuid NOT NULL,
    membership_id uuid NOT NULL,
    duty text NOT NULL CHECK (duty IN ('STUDENT', 'TEACHING_ASSISTANT')),
    granted_by uuid NOT NULL,
    granted_at timestamptz NOT NULL DEFAULT now(),
    revoked_at timestamptz,
    reason varchar(500) NOT NULL,
    revocation_reason varchar(500),
    FOREIGN KEY (class_id, group_id) REFERENCES class_group(class_id, group_id),
    FOREIGN KEY (class_id, membership_id) REFERENCES class_membership(class_id, membership_id)
);
CREATE UNIQUE INDEX assignment_current ON group_assignment(group_id, membership_id) WHERE revoked_at IS NULL;
CREATE INDEX assignment_by_membership ON group_assignment(membership_id, group_id) WHERE revoked_at IS NULL;

CREATE TABLE classroom_request (
    actor_id uuid NOT NULL,
    operation varchar(160) NOT NULL,
    request_key varchar(128) NOT NULL,
    fingerprint char(64) NOT NULL,
    response text,
    expires_at timestamptz NOT NULL DEFAULT (now() + interval '24 hours'),
    PRIMARY KEY (actor_id, operation, request_key)
);
CREATE INDEX classroom_request_expiry ON classroom_request(expires_at);
