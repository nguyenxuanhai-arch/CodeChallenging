\set ON_ERROR_STOP on
BEGIN;
DO $$
BEGIN
    IF current_database() <> 'submission_test' THEN
        RAISE EXCEPTION 'Expected isolated submission_test database';
    END IF;
END $$;
SELECT gen_random_uuid() AS id \gset
INSERT INTO submission_request VALUES (:'id',:'id','fixture','f',:'id',NULL,'COMMITTED',NULL);
INSERT INTO code_snapshot VALUES (:'id',:'id','v68','C','int main(){}');
INSERT INTO judging_config_version VALUES (:'id',jsonb_build_object('configId',:'id','problemId','p68','problemVersionId','v68',
    'testSuiteVersionId','s68','comparatorVersionId','00000000-0000-0000-0000-000000000000',
    'language','C',
    'runtimeDigest','sha256:'||repeat('a',64),'engineRevision','engine',
    'cpuMs',1000,'wallMs',5000,'memoryBytes',268435456,
    'testCount',1,'verified',true,
    'gradingConfigId','g',
    'execution',jsonb_build_object('toolchain','fixture','compileArgs',jsonb_build_array('cc'),
    'runArgs',jsonb_build_array('./a.out'),'mandatoryTestCaseIds',jsonb_build_array('00000000-0000-0000-0000-000000000068'),
    'testCaseIds',jsonb_build_array('00000000-0000-0000-0000-000000000068'))));
INSERT INTO submission_receipt(receipt_id,user_id,code_snapshot_id,problem_id,problem_version_id,initial_config_id,context_snapshot,received_at,eligible_for_grade) VALUES (:'id',:'id',:'id','p68','v68',:'id','{}',now(),false);
INSERT INTO judging_run(judging_run_id,receipt_id,run_no,base_version,config_id,scoring_snapshot) VALUES (:'id',:'id',1,0,:'id','{"mode":"ALL_OR_NOTHING","maximum":100,"groups":[]}');
INSERT INTO submission_outbox(event_id,event_type,operation_id,receipt_id,judging_run_id) VALUES (:'id','JudgingRunRequested',:'id',:'id',:'id');
COMMIT;
SELECT :'id';
