-- V3 expects at most one unpublished version per problem. Stage only surplus
-- drafts and their dependents in V3's transaction, without changing V1-V4.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM "${flyway:defaultSchema}".flyway_schema_history
                   WHERE version = '2' AND success)
       OR EXISTS (SELECT FROM "${flyway:defaultSchema}".flyway_schema_history
                  WHERE version = '3' AND success) THEN
        RETURN;
    END IF;

    LOCK TABLE problem, problem_version, problem_version_topic, problem_version_tag,
        public_example IN ACCESS EXCLUSIVE MODE;
    CREATE TEMP TABLE cc66_drafts ON COMMIT DROP AS
        SELECT v.* FROM problem_version v
        WHERE v.published_at IS NULL AND EXISTS (
            SELECT FROM problem_version newer
            WHERE newer.problem_id = v.problem_id AND newer.published_at IS NULL
              AND newer.version_no > v.version_no
        );

    CREATE TEMP TABLE cc66_topics ON COMMIT DROP AS
        SELECT t.* FROM problem_version_topic t JOIN cc66_drafts USING (problem_version_id);
    CREATE TEMP TABLE cc66_tags ON COMMIT DROP AS
        SELECT t.* FROM problem_version_tag t JOIN cc66_drafts USING (problem_version_id);
    CREATE TEMP TABLE cc66_samples ON COMMIT DROP AS
        SELECT e.* FROM public_example e JOIN cc66_drafts USING (problem_version_id);

    DELETE FROM problem_version_topic WHERE problem_version_id IN (SELECT problem_version_id FROM cc66_drafts);
    DELETE FROM problem_version_tag WHERE problem_version_id IN (SELECT problem_version_id FROM cc66_drafts);
    DELETE FROM public_example WHERE problem_version_id IN (SELECT problem_version_id FROM cc66_drafts);
    DELETE FROM problem_version WHERE problem_version_id IN (SELECT problem_version_id FROM cc66_drafts);
END $$;
