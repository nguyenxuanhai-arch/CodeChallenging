package com.codechallenge.submission.submission_service.submission;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class AttemptResults {
    private final SubmissionStore store;
    private final Results results;

    AttemptResults(SubmissionStore store, Results results) {
        this.store = store;
        this.results = results;
    }

    record Test(String testCaseId, String outcome, Long cpuMs, Long peakBytes, String skipReason) {}

    record Input(
            String operationId,
            String workerId,
            String testSuiteVersionId,
            long leaseGeneration,
            String outcome,
            List<Test> tests,
            String infraErrorCode,
            Long cpuMs,
            Long peakBytes,
            String restrictedDiagnosticRef) {}

    private record Context(Submission.Config config, Submission.Scoring scoring, boolean preview) {}

    private static final Set<String> RETRYABLE =
            Set.of("WORKER_LOST", "SANDBOX_UNAVAILABLE", "DEPENDENCY_UNAVAILABLE", "RUNNER_TIMEOUT");
    private static final Set<String> OUTCOMES = Set.of("PASS", "WA", "TLE", "MLE", "RE", "CE", "SKIPPED");

    Map<String, Object> recordResult(UUID run, UUID id, Input input) {
        if (!AttemptController.valid(input.operationId())
                || input.tests() == null
                || input.outcome() == null
                || !Set.of("JUDGED", "SYSTEM_ERROR").contains(input.outcome())
                || negative(input.cpuMs())
                || negative(input.peakBytes())
                || input.restrictedDiagnosticRef() != null && !AttemptController.valid(input.restrictedDiagnosticRef()))
            throw Submission.invalid();
        String hash = store.fingerprint(input);
        return store.tx().execute(tx -> {
            var context = store.db()
                    .query(
                            """
                SELECT config,scoring_snapshot,rejudge_batch_id FROM judging_attempt a JOIN judging_run r USING(judging_run_id)
                JOIN judging_config_version c USING(config_id)
                WHERE a.attempt_id=? AND r.judging_run_id=? AND a.worker_id=? AND a.lease_generation=? FOR UPDATE OF a
                """,
                            (rs, i) -> new Context(
                                    store.read(rs.getString(1), Submission.Config.class),
                                    store.read(rs.getString(2), Submission.Scoring.class),
                                    rs.getObject(3) != null),
                            id,
                            run,
                            input.workerId(),
                            input.leaseGeneration());
            if (context.isEmpty()) throw AttemptController.stale();
            var ctx = context.getFirst();
            if (!ctx.config().testSuiteVersionId().equals(input.testSuiteVersionId())) throw AttemptController.stale();
            var prior = store.db()
                    .queryForList(
                            "SELECT * FROM attempt_delivery WHERE operation_id=? OR attempt_id=?",
                            input.operationId(),
                            id);
            if (!prior.isEmpty()) {
                var row = prior.getFirst();
                if (!id.equals(row.get("attempt_id")) || !hash.equals(row.get("fingerprint"))) throw conflict();
                return response(id, input, "REPLAYED", row.get("effect").toString());
            }
            boolean error = "SYSTEM_ERROR".equals(input.outcome());
            var completion = validate(run, id, input, ctx.config(), ctx.scoring());
            // D21 describes this attempt only. D22 may queue a new attempt on the same run.
            String effect = error ? "SYSTEM_ERROR" : ctx.preview() ? "PREVIEW_ONLY" : "EFFECTIVE";
            if (store.db()
                            .update(
                                    "INSERT INTO attempt_delivery VALUES (?,?,?,?) ON CONFLICT DO NOTHING",
                                    input.operationId(),
                                    id,
                                    hash,
                                    effect)
                    != 1) throw conflict();
            if (error && RETRYABLE.contains(input.infraErrorCode())) {
                if (!Boolean.TRUE.equals(store.db()
                        .queryForObject("SELECT recover_expired(?,?)", Boolean.class, id, input.infraErrorCode())))
                    throw AttemptController.stale();
            } else results.finish(completion);
            store.db()
                    .update(
                            "UPDATE judging_attempt SET restricted_diagnostic_ref=?,failure_code=? WHERE attempt_id=?",
                            input.restrictedDiagnosticRef(),
                            input.infraErrorCode(),
                            id);
            for (Test test : input.tests()) {
                store.db()
                        .update(
                                """
                INSERT INTO judging_test_result(attempt_id,test_case_id,test_suite_version_id,outcome,cpu_ms,peak_bytes,skip_reason)
                VALUES (?,?,?,?,?,?,?)
                """,
                                id,
                                test.testCaseId(),
                                input.testSuiteVersionId(),
                                test.outcome(),
                                test.cpuMs(),
                                test.peakBytes(),
                                test.skipReason());
            }
            return response(id, input, "RECORDED", effect);
        });
    }

    private static Submission.Failure conflict() {
        return new Submission.Failure(409, "RESULT_CONFLICT");
    }

    private static boolean negative(Long value) {
        return value != null && value < 0;
    }

    private static Map<String, Object> response(UUID id, Input input, String state, String effect) {
        return Map.of("attemptId", id, "operationId", input.operationId(), "state", state, "resultEffect", effect);
    }

    static Submission.Completion validate(
            UUID run, UUID id, Input input, Submission.Config config, Submission.Scoring scoring) {
        boolean error = "SYSTEM_ERROR".equals(input.outcome());
        if (error ? !AttemptController.valid(input.infraErrorCode()) : input.infraErrorCode() != null)
            throw Submission.invalid();
        var ids = config.execution().testCaseIds();
        if (ids == null || ids.size() != config.testCount()) throw Submission.unavailable();
        var required = config.execution().mandatoryTestCaseIds();
        if (required == null || required.isEmpty()) throw Submission.unavailable();
        boolean partial = "PARTIAL".equals(scoring.mode());
        var failed = new HashSet<String>();
        var skipped = new HashSet<String>();
        int index = 0;
        var passed = new HashSet<String>();
        var groups = new HashSet<Integer>();
        String verdict = "AC";
        for (var test : input.tests()) {
            if (test == null
                    || index >= ids.size()
                    || !ids.get(index++).equals(test.testCaseId())
                    || test.outcome() == null
                    || !OUTCOMES.contains(test.outcome())
                    || negative(test.cpuMs())
                    || negative(test.peakBytes())) throw Submission.invalid();
            if ("SKIPPED".equals(test.outcome())) {
                if (!AttemptController.valid(test.skipReason())) throw Submission.invalid();
                skipped.add(test.testCaseId());
                continue;
            }
            if (test.skipReason() != null) throw Submission.invalid();
            if (!error && ("CE".equals(verdict) || ("ALL_OR_NOTHING".equals(scoring.mode()) && !"AC".equals(verdict))))
                throw Submission.invalid();
            if (partial && !"CE".equals(test.outcome()) && !required.contains(test.testCaseId())) continue;
            if ("PASS".equals(test.outcome())) passed.add(test.testCaseId());
            else {
                if ("CE".equals(test.outcome()) && index != 1) throw Submission.invalid();
                failed.add(test.testCaseId());
                if ("AC".equals(verdict)) verdict = test.outcome();
            }
        }
        if (!error && !skipped.isEmpty() && !"CE".equals(verdict)) {
            if (partial || failed.isEmpty()) throw Submission.invalid();
            for (String skip : skipped) {
                boolean allowed = failed.stream()
                        .anyMatch(f -> ids.indexOf(f) < ids.indexOf(skip)
                                && ("ALL_OR_NOTHING".equals(scoring.mode())
                                        || scoring.groups().stream()
                                                .anyMatch(g -> g.testRefs().contains(f)
                                                        && g.testRefs().contains(skip))));
                if (!allowed) throw Submission.invalid();
            }
        }
        if (!error
                && (index != ids.size()
                        || ("AC".equals(verdict) && passed.size() != (partial ? required.size() : ids.size()))))
            throw Submission.invalid();
        for (var group : scoring.groups()) {
            if (!ids.containsAll(group.testRefs())) throw Submission.invalid();
            if (passed.containsAll(group.testRefs())) groups.add(group.ordinal());
        }
        return new Submission.Completion(
                UUID.randomUUID(),
                run,
                id,
                input.leaseGeneration(),
                input.workerId(),
                error ? "SYSTEM_ERROR" : verdict,
                passed.size(),
                groups,
                input.cpuMs() == null ? 0 : input.cpuMs(),
                0,
                input.peakBytes() == null ? 0 : input.peakBytes());
    }
}
