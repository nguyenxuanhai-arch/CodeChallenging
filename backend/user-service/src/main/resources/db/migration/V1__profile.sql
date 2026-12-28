CREATE TABLE profile (
    user_id uuid PRIMARY KEY,
    display_name text NOT NULL,
    avatar_ref text,
    version_no bigint NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now()
);
