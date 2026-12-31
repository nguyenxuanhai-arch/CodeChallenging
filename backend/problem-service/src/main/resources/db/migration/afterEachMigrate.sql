-- Restore before V3 commits. Any error rolls back both staging and migration.
DO $$
BEGIN
    IF to_regclass('pg_temp.cc66_drafts') IS NULL THEN
        RETURN;
    END IF;

    INSERT INTO problem_version SELECT * FROM pg_temp.cc66_drafts;
    INSERT INTO problem_version_topic SELECT * FROM pg_temp.cc66_topics;
    INSERT INTO problem_version_tag SELECT * FROM pg_temp.cc66_tags;
    INSERT INTO public_example SELECT * FROM pg_temp.cc66_samples;
    INSERT INTO version_control(problem_version_id, problem_id, state, comparator_version_id)
        SELECT problem_version_id, problem_id, 'ARCHIVED', '00000000-0000-0000-0000-000000000000'
        FROM pg_temp.cc66_drafts;
    DROP TABLE pg_temp.cc66_drafts, pg_temp.cc66_topics, pg_temp.cc66_tags, pg_temp.cc66_samples;
END $$;
