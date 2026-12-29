CREATE COLLATION catalog_vi (provider = icu, locale = 'vi');
CREATE DOMAIN catalog_id AS varchar(96) CHECK (VALUE ~ '^[A-Za-z0-9][A-Za-z0-9_-]*$');

CREATE TABLE problem (
    problem_id catalog_id PRIMARY KEY,
    slug text UNIQUE NOT NULL,
    visibility text NOT NULL CHECK (visibility IN ('PUBLIC', 'PRIVATE', 'CLASS')),
    state text NOT NULL CHECK (state IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    current_version_id catalog_id,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (state <> 'PUBLISHED' OR current_version_id IS NOT NULL)
);

CREATE TABLE problem_version (
    problem_version_id catalog_id PRIMARY KEY,
    problem_id catalog_id NOT NULL REFERENCES problem,
    version_no integer NOT NULL CHECK (version_no > 0),
    title varchar(240) NOT NULL CHECK (length(title) > 0),
    difficulty text NOT NULL CHECK (difficulty IN ('EASY','MEDIUM','HARD')),
    statement text NOT NULL CHECK (length(statement) BETWEEN 1 AND 100000),
    input_spec text NOT NULL CHECK (length(input_spec) BETWEEN 1 AND 10000),
    output_spec text NOT NULL CHECK (length(output_spec) BETWEEN 1 AND 10000),
    constraints_text text NOT NULL CHECK (length(constraints_text) BETWEEN 1 AND 10000),
    languages text[] NOT NULL CHECK (cardinality(languages) BETWEEN 1 AND 4
        AND languages <@ ARRAY['C','CPP','JAVA','PYTHON'] AND array_ndims(languages) = 1),
    time_limit_ms integer NOT NULL CHECK (time_limit_ms > 0),
    memory_limit_mib integer NOT NULL CHECK (memory_limit_mib > 0),
    edited_by uuid NOT NULL,
    change_reason text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    UNIQUE (problem_id, version_no),
    UNIQUE (problem_id, problem_version_id)
);

ALTER TABLE problem ADD FOREIGN KEY (problem_id, current_version_id)
    REFERENCES problem_version (problem_id, problem_version_id);
CREATE INDEX problem_listing ON problem (visibility, state, current_version_id);

CREATE TABLE topic (topic_id catalog_id PRIMARY KEY, name text NOT NULL);
CREATE TABLE tag (tag_id catalog_id PRIMARY KEY, name text NOT NULL);
CREATE TABLE problem_version_topic (
    problem_version_id catalog_id REFERENCES problem_version,
    topic_id catalog_id REFERENCES topic,
    PRIMARY KEY (problem_version_id, topic_id)
);
CREATE TABLE problem_version_tag (
    problem_version_id catalog_id REFERENCES problem_version,
    tag_id catalog_id REFERENCES tag,
    PRIMARY KEY (problem_version_id, tag_id)
);

-- CC-66 copies only approved public pairs from a sealed suite before publishing.
CREATE TABLE public_example (
    problem_version_id catalog_id REFERENCES problem_version,
    ordinal integer CHECK (ordinal > 0),
    test_suite_version_id catalog_id NOT NULL,
    input varchar(16000) NOT NULL,
    output varchar(16000) NOT NULL,
    PRIMARY KEY (problem_version_id, ordinal)
);

CREATE FUNCTION guard_current_version() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.current_version_id IS NOT NULL AND NOT EXISTS (
        SELECT FROM problem_version WHERE problem_version_id = NEW.current_version_id
        AND problem_id = NEW.problem_id AND published_at IS NOT NULL
    ) THEN RAISE EXCEPTION 'Invalid publication'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_current BEFORE INSERT OR UPDATE ON problem
    FOR EACH ROW EXECUTE FUNCTION guard_current_version();

CREATE FUNCTION guard_publication() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME = 'problem_version' THEN
        IF OLD.published_at IS NOT NULL THEN RAISE EXCEPTION 'Immutable version'; END IF;
    ELSE
        PERFORM 1 FROM problem_version
            WHERE problem_version_id IN (OLD.problem_version_id, NEW.problem_version_id)
            ORDER BY problem_version_id FOR UPDATE;
        IF EXISTS (SELECT FROM problem_version
            WHERE problem_version_id IN (OLD.problem_version_id, NEW.problem_version_id)
            AND published_at IS NOT NULL) THEN RAISE EXCEPTION 'Immutable publication'; END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER freeze_version BEFORE UPDATE OR DELETE ON problem_version
    FOR EACH ROW EXECUTE FUNCTION guard_publication();
CREATE TRIGGER freeze_topic BEFORE INSERT OR UPDATE OR DELETE ON problem_version_topic
    FOR EACH ROW EXECUTE FUNCTION guard_publication();
CREATE TRIGGER freeze_tag BEFORE INSERT OR UPDATE OR DELETE ON problem_version_tag
    FOR EACH ROW EXECUTE FUNCTION guard_publication();
CREATE TRIGGER freeze_example BEFORE INSERT OR UPDATE OR DELETE ON public_example
    FOR EACH ROW EXECUTE FUNCTION guard_publication();

CREATE FUNCTION catalog_fold(value text) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT trim(regexp_replace(translate(lower(normalize(value, NFD)), 'đ' ||
        U&'\0300\0301\0303\0309\0323\0302\0306\031B', 'd'), '[[:space:]]+', ' ', 'g'))
$$;
