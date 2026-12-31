package com.codechallenge.submission.submission_service.submission;

import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class Results {
    private final SubmissionStore store;

    Results(SubmissionStore store) {
        this.store = store;
    }

    private record Run(
            UUID receipt, UUID batch, String lab, boolean eligible, String scoring, String config, UUID operation) {}

    // CC-68 calls this boundary after authenticating the worker and checking the pinned test set.
    void finish(Submission.Completion data) {
        if (data.operationId() == null
                || data.passedGroups() == null
                || data.cpuMs() < 0
                || data.wallMs() < 0
                || data.peakBytes() < 0) throw Submission.invalid();
        store.tx().executeWithoutResult(status -> {
            var fingerprint = store.fingerprint(new Submission.Completion(
                    data.operationId(),
                    data.runId(),
                    data.attemptId(),
                    data.generation(),
                    data.workerId(),
                    data.verdict(),
                    data.passed(),
                    new java.util.TreeSet<>(data.passedGroups()),
                    data.cpuMs(),
                    data.wallMs(),
                    data.peakBytes()));
            var attempts = store.db()
                    .queryForList(
                            """
                    SELECT result_operation_id,result_fingerprint FROM judging_attempt
                    WHERE attempt_id=? AND judging_run_id=? AND worker_id=? AND lease_generation=? FOR UPDATE
                    """,
                            data.attemptId(),
                            data.runId(),
                            data.workerId(),
                            data.generation());
            if (attempts.isEmpty()) throw new Submission.Failure(409, "STALE_ATTEMPT");
            var prior = attempts.getFirst();
            if (prior.get("result_operation_id") != null) {
                if (data.operationId().equals(prior.get("result_operation_id"))
                        && fingerprint.equals(prior.get("result_fingerprint"))) return;
                throw new Submission.Failure(409, "RESULT_CONFLICT");
            }
            if (Boolean.TRUE.equals(store.db()
                    .queryForObject(
                            "SELECT EXISTS(SELECT 1 FROM judging_attempt WHERE result_operation_id=?)",
                            Boolean.class,
                            data.operationId()))) throw new Submission.Failure(409, "RESULT_CONFLICT");
            var batches = store.db()
                    .queryForList(
                            """
                    SELECT b.state FROM rejudge_batch b JOIN judging_run r ON r.rejudge_batch_id=b.batch_id
                    WHERE r.judging_run_id=? FOR SHARE OF b
                    """,
                            String.class,
                            data.runId());
            if (!batches.isEmpty() && !"RUNNING".equals(batches.getFirst()))
                throw new Submission.Failure(409, "BATCH_CLOSED");
            var rows = store.db()
                    .query(
                            """
                    SELECT r.receipt_id,r.rejudge_batch_id,p.lab_id,p.eligible_for_grade,
                        r.scoring_snapshot,c.config,q.operation_id
                    FROM judging_run r JOIN submission_receipt p USING(receipt_id)
                    JOIN submission_request q USING(receipt_id) JOIN judging_config_version c USING(config_id)
                    JOIN judging_attempt a USING(judging_run_id)
                    WHERE r.judging_run_id=? AND a.attempt_id=? AND a.lease_generation=? AND a.worker_id=?
                      AND a.expires_at>clock_timestamp() AND a.state='RUNNING' AND r.state='RUNNING'
                      AND NOT EXISTS (SELECT 1 FROM judging_attempt newer WHERE newer.judging_run_id=r.judging_run_id
                          AND newer.lease_generation>a.lease_generation)
                    FOR UPDATE OF r,a
                    """,
                            (rs, i) -> new Run(
                                    rs.getObject(1, UUID.class),
                                    rs.getObject(2, UUID.class),
                                    rs.getString(3),
                                    rs.getBoolean(4),
                                    rs.getString(5),
                                    rs.getString(6),
                                    rs.getObject(7, UUID.class)),
                            data.runId(),
                            data.attemptId(),
                            data.generation(),
                            data.workerId());
            if (rows.size() != 1) throw new Submission.Failure(409, "STALE_ATTEMPT");
            var run = rows.getFirst();
            var scoring = store.read(run.scoring(), Submission.Scoring.class);
            var config = store.read(run.config(), Submission.Config.class);
            int count = config.testCount();
            if ("PARTIAL".equals(scoring.mode())
                    && config.execution() != null
                    && config.execution().mandatoryTestCaseIds() != null)
                count = config.execution().mandatoryTestCaseIds().size();
            var score = scoring.score(data.verdict(), data.passed(), count, data.passedGroups());
            var state = score == null ? "SYSTEM_ERROR" : "FINISHED";
            int writes = store.db()
                    .update(
                            """
                    UPDATE judging_attempt SET result_operation_id=?,result_fingerprint=?,state=?,cpu_ms=?,wall_ms=?,peak_bytes=?,public_diagnostic=?
                    WHERE attempt_id=? AND expires_at>clock_timestamp()
                    """,
                            data.operationId(),
                            fingerprint,
                            state,
                            data.cpuMs(),
                            data.wallMs(),
                            data.peakBytes(),
                            "CE".equals(data.verdict()) ? "COMPILATION_FAILED" : null,
                            data.attemptId());
            if (writes != 1) throw new Submission.Failure(409, "STALE_ATTEMPT");
            store.db()
                    .update(
                            """
                    UPDATE judging_run SET state=?,selected_attempt_id=?,technical_verdict=?,raw_score=?,
                        passed_count=?,total_count=?,finalized_at=clock_timestamp() WHERE judging_run_id=?
                    """,
                            state,
                            data.attemptId(),
                            data.verdict(),
                            score,
                            data.passed(),
                            count,
                            data.runId());
            if (score != null) {
                for (var group : scoring.groups()) {
                    boolean passed = data.passedGroups().contains(group.ordinal());
                    store.db()
                            .update(
                                    "INSERT INTO judging_group_result VALUES (?,?,?,?)",
                                    data.runId(),
                                    group.ordinal(),
                                    passed ? group.points() : java.math.BigDecimal.ZERO,
                                    passed);
                }
            }
            if (run.batch() == null && score == null && run.lab() != null) {
                store.event(
                        "LabGradeSourceChanged",
                        run.operation(),
                        run.receipt(),
                        data.runId(),
                        null,
                        store.nextSource(run.lab()));
            }
            if (run.batch() == null && score != null) {
                Long seq = store.nextSource(run.lab());
                if (run.eligible()) store.transition(run.lab(), run.operation(), "APPLIED", seq);
                if (seq != null)
                    store.event("LabGradeSourceChanged", run.operation(), run.receipt(), data.runId(), null, seq);
                activate(run.receipt(), data.runId(), run.operation(), 0, "judging-service", "INITIAL", seq);
            }
        });
    }

    void activate(UUID receipt, UUID run, UUID operation, int base, String actor, String reason, Long seq) {
        if (base > 0
                && store.db()
                                .update(
                                        """
                UPDATE submission_result_version SET superseded_at=clock_timestamp()
                WHERE receipt_id=? AND result_version_no=? AND superseded_at IS NULL
                """,
                                        receipt,
                                        base)
                        != 1) throw new Submission.Failure(409, "STALE_PREVIEW");
        store.db()
                .update(
                        """
                INSERT INTO submission_result_version(receipt_id,result_version_no,judging_run_id,operation_id,
                    applied_by,reason) VALUES (?,?,?,?,?,?)
                """,
                        receipt,
                        base + 1,
                        run,
                        operation,
                        actor,
                        reason);
        store.event("SubmissionResultEffective", operation, receipt, run, base + 1, seq);
    }
}
