package com.codechallenge.submission.submission_service.submission;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/submission")
class AttemptController {
    private final JwtDecoder decoder;
    private final SubmissionStore store;
    private final AttemptResults results;

    AttemptController(JwtDecoder decoder, SubmissionStore store, AttemptResults results) {
        this.decoder = decoder;
        this.store = store;
        this.results = results;
    }

    String identity(HttpHeaders headers, String scope) {
        var values = headers.get(HttpHeaders.AUTHORIZATION);
        if (values == null || values.size() != 1 || !values.getFirst().matches("Bearer [^,\\s]+"))
            throw new Submission.Failure(401, "UNAUTHORIZED");
        try {
            var jwt = decoder.decode(values.getFirst().substring(7));
            boolean inspector = "lease:inspect".equals(scope);
            String worker = jwt.getClaimAsString("workerId");
            if (!List.of("submission-service").equals(jwt.getAudience())
                    || !scope.equals(jwt.getClaimAsString("scope"))
                    || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(Instant.now())
                    || !(inspector ? "problem-service" : "judging-service").equals(jwt.getSubject())
                    || (!inspector
                            && (Submission.blank(worker)
                                    || !("judging-" + worker).equals(jwt.getClaimAsString("client_id")))))
                throw forbidden();
            return worker;
        } catch (JwtException | IllegalArgumentException failure) {
            throw new Submission.Failure(401, "UNAUTHORIZED");
        }
    }

    private static Submission.Failure forbidden() {
        return new Submission.Failure(403, "FORBIDDEN");
    }

    static Submission.Failure stale() {
        return new Submission.Failure(409, "LEASE_STALE");
    }

    static boolean valid(String id) {
        return id != null && id.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}");
    }

    record Claim(String workerId, String claimId) {}

    record Lease(
            UUID judgingRunId,
            UUID attemptId,
            String workerId,
            UUID receiptId,
            String problemVersionId,
            String testSuiteVersionId,
            String runtimeVersionId,
            long leaseGeneration,
            Instant expiresAt,
            String language,
            long timeLimitMs,
            long memoryLimitBytes,
            String validUntilClockSource) {}

    @PostMapping("/judging-runs/{run}/attempt-claims")
    @ResponseStatus(HttpStatus.CREATED)
    Lease claim(
            @PathVariable UUID run,
            @RequestHeader HttpHeaders headers,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody Claim input) {
        String worker = identity(headers, "attempt:claim");
        if (!worker.equals(input.workerId())) throw forbidden();
        if (headers.containsKey("Idempotency-Key")
                        && headers.get("Idempotency-Key").size() > 1
                || !valid(input.claimId())
                || key == null
                || !key.matches("[A-Za-z0-9._-]{16,128}")) throw new Submission.Failure(400, "INVALID_CLAIM");
        return store.tx().execute(tx -> {
            var configs = store.db()
                    .query(
                            "SELECT config FROM judging_run JOIN judging_config_version USING(config_id) WHERE judging_run_id=?",
                            (rs, i) -> store.read(rs.getString(1), Submission.Config.class),
                            run);
            if (configs.isEmpty()) throw Submission.missing();
            var c = configs.getFirst();
            if (Boolean.TRUE.equals(store.db()
                    .queryForObject(
                            """
                            SELECT EXISTS(SELECT 1 FROM judging_reconciliation WHERE judging_run_id=?)
                                OR EXISTS(SELECT 1 FROM judging_run WHERE judging_run_id=?
                                    AND delivery_failure_code='MISSING_TEST_MANIFEST')
                            """,
                            Boolean.class,
                            run,
                            run))) throw new Submission.Failure(409, "MISSING_TEST_MANIFEST");
            if (c.runtimeDigest() == null
                    || !c.runtimeDigest().matches("sha256:[a-f0-9]{64}")
                    || c.execution() == null
                    || c.execution().testCaseIds() == null
                    || c.execution().mandatoryTestCaseIds() == null
                    || c.execution().mandatoryTestCaseIds().isEmpty()
                    || c.execution().testCaseIds().size() != c.testCount()
                    || c.wallMs() <= 0
                    || c.testCount() < 1
                    || c.wallMs() > (Integer.MAX_VALUE - 60L) * 1000 / c.testCount()) throw Submission.unavailable();
            long budget = 30 + Math.ceilDiv(c.wallMs() * c.testCount(), 1000L);
            String fingerprint = store.fingerprint(input);
            int inserted = store.db()
                    .update(
                            """
                INSERT INTO attempt_claim_request(claim_id,worker_id,request_key,judging_run_id,fingerprint)
                VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING
                """,
                            input.claimId(),
                            worker,
                            key,
                            run,
                            fingerprint);
            if (inserted == 0
                    && !Boolean.TRUE.equals(store.db()
                            .queryForObject(
                                    """
                SELECT EXISTS(SELECT 1 FROM attempt_claim_request WHERE claim_id=? AND worker_id=?
                    AND request_key=? AND judging_run_id=? AND fingerprint=?)
                """,
                                    Boolean.class,
                                    input.claimId(),
                                    worker,
                                    key,
                                    run,
                                    fingerprint))) throw new Submission.Failure(409, "CLAIM_CONFLICT");
            UUID id = store.db()
                    .queryForObject(
                            "SELECT (claim_attempt(?,?,?,?)).attempt_id",
                            UUID.class,
                            run,
                            input.claimId(),
                            worker,
                            (int) budget);
            if (id == null) throw stale();
            return read(id, worker, null, null);
        });
    }

    @GetMapping("/judging-attempts/{id}/lease")
    Lease inspect(
            @PathVariable UUID id,
            @RequestParam long leaseGeneration,
            @RequestParam String workerId,
            @RequestParam String testSuiteVersionId,
            @RequestHeader HttpHeaders headers) {
        identity(headers, "lease:inspect");
        return read(id, workerId, leaseGeneration, testSuiteVersionId);
    }

    private Lease read(UUID id, String worker, Long generation, String suite) {
        var rows = store.db()
                .query(
                        """
                SELECT a.*,r.receipt_id,c.config FROM judging_attempt a JOIN judging_run r USING(judging_run_id)
                JOIN judging_config_version c USING(config_id)
                WHERE a.attempt_id=? AND a.worker_id=? AND a.state='RUNNING' AND r.state='RUNNING'
                AND a.expires_at>clock_timestamp() AND (r.rejudge_batch_id IS NULL OR EXISTS
                (SELECT 1 FROM rejudge_batch b WHERE b.batch_id=r.rejudge_batch_id AND b.state='RUNNING'))
                """,
                        (rs, i) -> {
                            var c = store.read(rs.getString("config"), Submission.Config.class);
                            return new Lease(
                                    rs.getObject("judging_run_id", UUID.class),
                                    id,
                                    worker,
                                    rs.getObject("receipt_id", UUID.class),
                                    c.problemVersionId(),
                                    c.testSuiteVersionId(),
                                    c.runtimeDigest().substring(7),
                                    rs.getLong("lease_generation"),
                                    rs.getTimestamp("expires_at").toInstant(),
                                    c.language(),
                                    c.cpuMs(),
                                    c.memoryBytes(),
                                    "SUBMISSION_SERVER");
                        },
                        id,
                        worker);
        if (rows.isEmpty()) throw stale();
        var lease = rows.getFirst();
        if (generation != null
                && (lease.leaseGeneration() != generation
                        || !lease.testSuiteVersionId().equals(suite))) throw stale();
        return lease;
    }

    private static final String ACTIVE_ATTEMPT =
            """
                WHERE a.attempt_id=? AND a.judging_run_id=? AND a.lease_generation=? AND a.worker_id=?
                AND a.state='RUNNING' AND r.state='RUNNING' AND a.expires_at>clock_timestamp()
                AND (r.rejudge_batch_id IS NULL OR EXISTS (SELECT 1 FROM rejudge_batch WHERE batch_id=r.rejudge_batch_id AND state='RUNNING'))
                """;

    record ExecutionConfig(
            UUID judgingRunId,
            UUID attemptId,
            long leaseGeneration,
            String configId,
            String testSuiteVersionId,
            String comparatorVersionId,
            String engineRevision,
            long wallTimeLimitMs,
            String toolchain,
            List<String> compileArgs,
            List<String> runArgs,
            Submission.Scoring scoring,
            List<String> testCaseIds,
            List<String> mandatoryTestCaseIds) {}

    @GetMapping("/judging-runs/{run}/attempts/{id}/execution-config")
    org.springframework.http.ResponseEntity<ExecutionConfig> executionConfig(
            @PathVariable UUID run,
            @PathVariable UUID id,
            @RequestParam long leaseGeneration,
            @RequestHeader HttpHeaders headers) {
        String worker = identity(headers, "attempt-source:read");
        var rows = store.db()
                .query(
                        """
                SELECT c.config, r.scoring_snapshot FROM judging_attempt a
                JOIN judging_run r USING(judging_run_id) JOIN judging_config_version c USING(config_id)
                """
                                + ACTIVE_ATTEMPT,
                        (rs, i) -> {
                            var config = store.read(rs.getString(1), Submission.Config.class);
                            var scoring = store.read(rs.getString(2), Submission.Scoring.class);
                            if (config.execution() == null) throw Submission.unavailable();
                            return new ExecutionConfig(
                                    run,
                                    id,
                                    leaseGeneration,
                                    config.configId(),
                                    config.testSuiteVersionId(),
                                    config.comparatorVersionId(),
                                    config.engineRevision(),
                                    config.wallMs(),
                                    config.execution().toolchain(),
                                    config.execution().compileArgs(),
                                    config.execution().runArgs(),
                                    scoring,
                                    config.execution().testCaseIds(),
                                    config.execution().mandatoryTestCaseIds());
                        },
                        id,
                        run,
                        leaseGeneration,
                        worker);
        if (rows.isEmpty()) throw stale();
        return org.springframework.http.ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(rows.getFirst());
    }

    @GetMapping("/judging-runs/{run}/attempts/{id}/source")
    org.springframework.http.ResponseEntity<Map<String, Object>> source(
            @PathVariable UUID run,
            @PathVariable UUID id,
            @RequestParam long leaseGeneration,
            @RequestHeader HttpHeaders headers) {
        String worker = identity(headers, "attempt-source:read");
        var rows = store.db()
                .query(
                        """
                SELECT p.receipt_id,s.problem_version_id,s.language,s.code_payload FROM judging_attempt a
                JOIN judging_run r USING(judging_run_id) JOIN submission_receipt p USING(receipt_id)
                JOIN code_snapshot s ON s.code_snapshot_id=p.code_snapshot_id
                """
                                + ACTIVE_ATTEMPT,
                        (rs, i) -> Map.<String, Object>of(
                                "attemptId",
                                id,
                                "receiptId",
                                rs.getObject(1),
                                "problemVersionId",
                                rs.getString(2),
                                "leaseGeneration",
                                leaseGeneration,
                                "language",
                                rs.getString(3),
                                "sourceCode",
                                rs.getString(4)),
                        id,
                        run,
                        leaseGeneration,
                        worker);
        if (rows.isEmpty()) throw stale();
        return org.springframework.http.ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(rows.getFirst());
    }

    @PutMapping("/judging-runs/{run}/attempts/{id}/result")
    Map<String, Object> result(
            @PathVariable UUID run,
            @PathVariable UUID id,
            @RequestHeader HttpHeaders headers,
            @RequestBody AttemptResults.Input input) {
        if (!identity(headers, "attempt-result:write").equals(input.workerId())) throw forbidden();
        return results.recordResult(run, id, input);
    }
}
