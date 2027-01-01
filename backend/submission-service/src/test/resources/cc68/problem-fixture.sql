\set ON_ERROR_STOP on
BEGIN;
DO $$
BEGIN
    IF current_database() <> 'problem_test' THEN
        RAISE EXCEPTION 'Expected isolated problem_test database';
    END IF;
END $$;
SET search_path=problem_v1,public;
INSERT INTO problem VALUES ('p68','p68','PUBLIC','DRAFT');
INSERT INTO problem_version VALUES ('v68','p68',1,'Fixture','EASY','x','x','x','x',ARRAY['C'],1000,256,gen_random_uuid(),'fixture');
INSERT INTO version_control(problem_version_id,problem_id,state,comparator_version_id) SELECT 'v68','p68','PUBLISHED',comparator_version_id FROM comparator_version LIMIT 1;
INSERT INTO test_suite_version SELECT 's68','v68',1,1,comparator_version_id,'DRAFT',gen_random_uuid(),'fixture' FROM version_control WHERE problem_version_id='v68';
INSERT INTO test_content VALUES ('00000000-0000-0000-0000-000000000068','0');
INSERT INTO test_case VALUES ('00000000-0000-0000-0000-000000000068','s68',1,'HIDDEN','00000000-0000-0000-0000-000000000068','00000000-0000-0000-0000-000000000068',true);
UPDATE test_suite_version SET state='VERIFIED',sealed_at=now(),verification_ref='fixture' WHERE test_suite_version_id='s68';
UPDATE test_suite_version SET state='PUBLISHED' WHERE test_suite_version_id='s68';
COMMIT;
