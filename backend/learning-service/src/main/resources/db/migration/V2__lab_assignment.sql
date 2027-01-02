-- CC-141: drafts, immutable assignment configuration and admission evidence.
CREATE TABLE lab_draft (
    draft_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    class_id uuid NOT NULL REFERENCES learning_class,
    created_by uuid NOT NULL,
    revision_no bigint NOT NULL DEFAULT 1 CHECK (revision_no > 0),
    body jsonb NOT NULL,
    published_lab_id uuid,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX lab_drafts_by_class ON lab_draft(class_id, draft_id);
CREATE TABLE lab (
    lab_id uuid PRIMARY KEY,
    class_id uuid NOT NULL REFERENCES learning_class,
    revision_no bigint NOT NULL DEFAULT 1,
    title varchar(240) NOT NULL,
    opens_at timestamptz NOT NULL,
    time_zone varchar(80) NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX labs_by_class ON lab(class_id, lab_id);
ALTER TABLE lab_draft ADD FOREIGN KEY (published_lab_id) REFERENCES lab;
CREATE TABLE lab_version (
    lab_version_id uuid PRIMARY KEY,
    lab_id uuid NOT NULL UNIQUE REFERENCES lab,
    max_score numeric NOT NULL CHECK (max_score > 0),
    body jsonb NOT NULL,
    published_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE lab_deadline_version (
    deadline_version_id uuid PRIMARY KEY,
    lab_id uuid NOT NULL REFERENCES lab,
    version_no bigint NOT NULL CHECK (version_no > 0),
    due_at timestamptz NOT NULL,
    changed_by uuid NOT NULL,
    reason varchar(500) NOT NULL,
    effective_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (lab_id, version_no)
);
CREATE TABLE lab_item_version (
    lab_item_id uuid PRIMARY KEY,
    lab_item_version_id uuid NOT NULL UNIQUE,
    lab_id uuid NOT NULL REFERENCES lab,
    lab_version_id uuid NOT NULL REFERENCES lab_version,
    ordinal integer NOT NULL CHECK (ordinal > 0),
    problem_version_id text NOT NULL,
    ai_policy_version_id uuid NOT NULL,
    setup jsonb NOT NULL,
    metadata jsonb NOT NULL,
    scoring jsonb NOT NULL,
    UNIQUE (lab_id, ordinal)
);
CREATE INDEX assigned_problem_version ON lab_item_version(problem_version_id, lab_id);
CREATE TABLE lab_assignment (
    lab_assignment_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    lab_id uuid NOT NULL REFERENCES lab,
    membership_id uuid NOT NULL REFERENCES class_membership,
    UNIQUE (lab_id, membership_id)
);
CREATE TABLE lab_assignment_revision (
    assignment_revision_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    lab_assignment_id uuid NOT NULL REFERENCES lab_assignment,
    membership_revision_id uuid NOT NULL REFERENCES class_membership_revision,
    granted_by uuid NOT NULL,
    reason varchar(500) NOT NULL,
    effective_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    superseded_at timestamptz
);
CREATE UNIQUE INDEX current_lab_assignment ON lab_assignment_revision(lab_assignment_id)
    WHERE superseded_at IS NULL;
CREATE TABLE lab_admission (
    operation_id uuid PRIMARY KEY,
    lab_item_id uuid NOT NULL REFERENCES lab_item_version,
    user_id uuid NOT NULL,
    fingerprint text NOT NULL,
    request jsonb NOT NULL,
    admission jsonb NOT NULL,
    expires_at timestamptz NOT NULL
);
CREATE TABLE lab_outbox (
    event_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    event_type text NOT NULL,
    lab_id uuid NOT NULL REFERENCES lab,
    aggregate_revision bigint NOT NULL,
    source_change_id uuid NOT NULL DEFAULT gen_random_uuid(),
    payload jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (lab_id, event_type, source_change_id)
);
-- CC-142 minimum: source operations block future publication until reconciled.
CREATE TABLE lab_grade_operation (
    operation_id uuid PRIMARY KEY,
    lab_id uuid NOT NULL REFERENCES lab,
    fingerprint text NOT NULL,
    affected_receipt_ids jsonb NOT NULL,
    state text NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING', 'RESOLVED')),
    registered_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    resolved_at timestamptz,
    source_seq bigint
);

-- CC-141 producer boundary for CC-153. Revocation and its event commit together.
CREATE FUNCTION lab_membership_revoked() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.state <> 'ACTIVE' OR NEW.role <> 'STUDENT' THEN
        INSERT INTO lab_outbox(event_type,lab_id,aggregate_revision,source_change_id,payload)
        SELECT 'LabAccessRevoked',l.lab_id,l.revision_no,NEW.membership_revision_id,
            jsonb_build_object('labId',l.lab_id,'membershipId',NEW.membership_id,
                'labAssignmentRevisionId',r.assignment_revision_id)
        FROM lab_assignment a JOIN lab l USING(lab_id)
        JOIN lab_assignment_revision r USING(lab_assignment_id)
        WHERE a.membership_id=NEW.membership_id AND r.superseded_at IS NULL
        ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER lab_access_change AFTER INSERT ON class_membership_revision
    FOR EACH ROW EXECUTE FUNCTION lab_membership_revoked();
