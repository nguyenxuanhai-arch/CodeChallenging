package com.codechallenge.submission.submission_service.submission;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class SubmissionTests {
    @Autowired
    SubmissionStore store;

    @Autowired
    Intake intake;

    @Autowired
    History history;

    @Autowired
    Rejudges rejudges;

    @Autowired
    Results results;

    @Autowired
    MockMvc mvc;

    @Autowired
    Flyway flyway;

    @MockitoBean
    Peers peers;

    @MockitoBean
    org.springframework.security.oauth2.jwt.JwtDecoder decoder;

    private void reader(String subject, String scope) {
        when(decoder.decode("fixture"))
                .thenReturn(org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture")
                        .header("alg", "RS256")
                        .issuer("auth-service")
                        .subject(subject)
                        .audience(List.of("submission-service"))
                        .claim("scope", scope)
                        .expiresAt(Instant.now().plusSeconds(60))
                        .build());
    }

    @Autowired
    AttemptController attemptApi;

    private org.springframework.http.HttpHeaders worker(String scope) {
        when(decoder.decode("worker"))
                .thenReturn(org.springframework.security.oauth2.jwt.Jwt.withTokenValue("worker")
                        .header("alg", "RS256")
                        .issuer("auth-service")
                        .subject("judging-service")
                        .audience(List.of("submission-service"))
                        .claim("scope", scope)
                        .claim("workerId", "alpha")
                        .claim("client_id", "judging-alpha")
                        .expiresAt(Instant.now().plusSeconds(60))
                        .build());
        var headers = new org.springframework.http.HttpHeaders();
        headers.setBearerAuth("worker");
        return headers;
    }

    @Test
    void partialUsesMandatoryDenominatorAndRejectsReorderedOrSkippedTests() {
        var config = new Submission.Config(
                "cfg",
                "p1",
                "v1",
                "suite",
                "cmp",
                "C",
                "sha256:" + "a".repeat(64),
                "judge",
                1000,
                5000,
                1024,
                2,
                true,
                "grading",
                new Submission.Execution(
                        "cc",
                        List.of(),
                        List.of("run"),
                        Instant.now(),
                        List.of("sample", "required"),
                        List.of("required")));
        var scoring = new Submission.Scoring("PARTIAL", java.math.BigDecimal.TEN, List.of());
        var sample = new AttemptResults.Test("sample", "WA", 1L, 1L, null);
        var pass = new AttemptResults.Test("required", "PASS", 1L, 1L, null);
        var skipped = new AttemptResults.Test("required", "SKIPPED", null, null, "EARLY_STOP");
        java.util.function.Function<List<AttemptResults.Test>, Submission.Completion> check =
                tests -> AttemptResults.validate(
                        user,
                        admin,
                        new AttemptResults.Input("op", "alpha", "suite", 1, "JUDGED", tests, null, 1L, 1L, null),
                        config,
                        scoring);
        var result = check.apply(List.of(sample, pass));
        assertEquals("AC", result.verdict());
        assertEquals(1, result.passed());
        assertThrows(Submission.Failure.class, () -> check.apply(List.of(pass, sample)));
        assertThrows(Submission.Failure.class, () -> check.apply(List.of(sample, skipped)));
    }

    private void configureWorker(String config, String suite) {
        org.mockito.Mockito.doReturn(new Submission.Config(
                        config,
                        "p1",
                        "v1",
                        suite,
                        "cmp",
                        "C",
                        "sha256:" + "a".repeat(64),
                        "judge",
                        1000,
                        5000,
                        1024,
                        2,
                        true,
                        "grading",
                        new Submission.Execution(
                                "cc",
                                List.of(),
                                List.of("run"),
                                Instant.now(),
                                List.of("t1", "t2"),
                                List.of("t1", "t2"))))
                .when(peers)
                .config(any(), any(), any(), any(), any());
    }

    private UUID queuedRun() {
        configureWorker("cfg-" + user, "suite");
        UUID receipt = intake.accept(user, "claim", input).receiptId();
        return store.db()
                .queryForObject("SELECT judging_run_id FROM judging_run WHERE receipt_id=?", UUID.class, receipt);
    }

    @Test
    void workerChecksScopeLeasePinnedTestsAndReplaysOnlyExactResult() {
        var run = queuedRun();
        String key = UUID.randomUUID().toString();
        var body = new AttemptController.Claim("alpha", key);
        assertThrows(Submission.Failure.class, () -> attemptApi.claim(run, worker("test-suite:read"), key, body));
        var lease = attemptApi.claim(run, worker("attempt:claim"), key, body);
        UUID id = lease.attemptId();
        assertEquals(lease, attemptApi.claim(run, worker("attempt:claim"), key, body));
        assertThrows(Submission.Failure.class, () -> attemptApi.source(run, id, 2, worker("attempt-source:read")));
        assertEquals(
                input.sourceCode(),
                attemptApi
                        .source(run, id, 1, worker("attempt-source:read"))
                        .getBody()
                        .get("sourceCode"));
        var pass = new AttemptResults.Test("t1", "PASS", 1L, 1L, null);
        var fail = new AttemptResults.Test("t2", "WA", 1L, 1L, null);
        var op = UUID.randomUUID().toString();
        var invalid =
                new AttemptResults.Input(op, "alpha", "suite", 1, "JUDGED", List.of(pass, pass), null, 1L, 1L, null);
        assertThrows(
                Submission.Failure.class, () -> attemptApi.result(run, id, worker("attempt-result:write"), invalid));
        var valid =
                new AttemptResults.Input(op, "alpha", "suite", 1, "JUDGED", List.of(pass, fail), null, 1L, 1L, null);
        assertEquals(
                "RECORDED",
                attemptApi
                        .result(run, id, worker("attempt-result:write"), valid)
                        .get("state"));
        assertEquals(
                "REPLAYED",
                attemptApi
                        .result(run, id, worker("attempt-result:write"), valid)
                        .get("state"));
        assertThrows(
                Submission.Failure.class, () -> attemptApi.result(run, id, worker("attempt-result:write"), invalid));
        assertThrows(Submission.Failure.class, () -> attemptApi.source(run, id, 1, worker("attempt-source:read")));
        assertEquals(
                2,
                store.db()
                        .queryForObject(
                                "SELECT count(*) FROM judging_test_result WHERE attempt_id=?", Integer.class, id));
    }

    @Test
    void infrastructureFailureSchedulesAnotherGenerationAndRejectsLateResult() {
        UUID run = queuedRun();
        String key = UUID.randomUUID().toString();
        var lease = attemptApi.claim(run, worker("attempt:claim"), key, new AttemptController.Claim("alpha", key));
        var failure = new AttemptResults.Input(
                UUID.randomUUID().toString(),
                "alpha",
                "suite",
                1,
                "SYSTEM_ERROR",
                List.of(),
                "SANDBOX_UNAVAILABLE",
                null,
                null,
                null);
        var response = attemptApi.result(run, lease.attemptId(), worker("attempt-result:write"), failure);
        assertEquals("SYSTEM_ERROR", response.get("resultEffect"));
        assertEquals(
                "SYSTEM_ERROR",
                attemptApi
                        .result(run, lease.attemptId(), worker("attempt-result:write"), failure)
                        .get("resultEffect"));
        assertEquals(
                "QUEUED",
                store.db().queryForObject("SELECT state FROM judging_run WHERE judging_run_id=?", String.class, run));
        String other = UUID.randomUUID().toString();
        var next = new AttemptController.Claim("alpha", other);
        assertThrows(Submission.Failure.class, () -> attemptApi.claim(run, worker("attempt:claim"), other, next));
        store.db().update("UPDATE judging_run SET retry_at=now() WHERE judging_run_id=?", run);
        assertEquals(
                2, attemptApi.claim(run, worker("attempt:claim"), other, next).leaseGeneration());
        assertThrows(
                Submission.Failure.class,
                () -> attemptApi.source(run, lease.attemptId(), 1, worker("attempt-source:read")));
        assertEquals(
                "REPLAYED",
                attemptApi
                        .result(run, lease.attemptId(), worker("attempt-result:write"), failure)
                        .get("state"));
    }

    private String uniqueLab() {
        String name = "lab-" + user;
        org.mockito.Mockito.doAnswer(call -> {
                    UUID op = call.getArgument(2);
                    var a = admission(op);
                    return new Submission.Admission(
                            op.toString(),
                            user.toString(),
                            a.admissionId(),
                            "class",
                            name,
                            "item",
                            "v1",
                            "item1",
                            "a1",
                            "m1",
                            "d1",
                            a.opensAt(),
                            a.deadlineAt(),
                            a.expiresAt(),
                            true,
                            "grading",
                            "v1",
                            "HIDDEN_MARKER",
                            "ai-v1",
                            Instant.parse("2020-01-01T00:00:00Z"),
                            a.scoring());
                })
                .when(peers)
                .permit(any(), any(), any(), any());
        return "/internal/v1/submission/labs/" + name;
    }

    @Test
    void operationIsRestrictedAndKeepsOldEvidence() throws Exception {
        String base = uniqueLab();
        UUID id = intake.accept(user, "one", lab).receiptId();
        UUID op = store.db()
                .queryForObject("SELECT operation_id FROM submission_request WHERE receipt_id=?", UUID.class, id);
        String path = base + "/grade-source-operations/" + op;
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        reader("judging-service", "grade-source:read");
        mvc.perform(get(path).header("Authorization", "Bearer fixture")).andExpect(status().isForbidden());
        reader("learning-service", "wrong");
        mvc.perform(get(path).header("Authorization", "Bearer fixture")).andExpect(status().isForbidden());
        reader("learning-service", "grade-source:read");
        mvc.perform(get(path.replace("lab-" + user, "unrelated")).header("Authorization", "Bearer fixture"))
                .andExpect(status().isNotFound());
        mvc.perform(get(path).header("Authorization", "Bearer fixture"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andExpect(jsonPath("$.appliedResults").isEmpty());
        UUID run = history.detail(user, id, null).submission().judgingRunId();
        results.finish(claim(run, "WA", 2));
        UUID batch = rejudges.create(admin, "change", new Submission.Rejudge(List.of(id), "fixed", "correction"));
        results.finish(claim(rejudges.preview(batch).differences().getFirst().runId(), "AC", 4));
        rejudges.preview(batch);
        rejudges.decide(admin, batch, true);
        mvc.perform(get(path).header("Authorization", "Bearer fixture"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("APPLIED"))
                .andExpect(jsonPath("$.sourceSeq").value(2))
                .andExpect(jsonPath("$.appliedResults[0].judgingRunId").value(run.toString()))
                .andExpect(jsonPath("$.appliedResults[0].resultVersion").value(1));
        mvc.perform(get(base + "/grade-source-operations/" + batch).header("Authorization", "Bearer fixture"))
                .andExpect(jsonPath("$.appliedResults[0].resultVersion").value(2));
    }

    @Test
    void snapshotDoesNotMixPagesOrLabs() throws Exception {
        String path = uniqueLab() + "/grade-source";
        reader("learning-service", "grade-source:read");
        intake.accept(user, "one", lab);
        UUID id = intake.accept(user, "two", lab).receiptId();
        var result = mvc.perform(get(path).param("limit", "1").header("Authorization", "Bearer fixture"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceSeq").value(2))
                .andReturn()
                .getResponse()
                .getContentAsString();
        var page = store.read(result, GradeSourceController.Page.class);
        results.finish(claim(history.detail(user, id, null).submission().judgingRunId(), "WA", 1));
        String old = path + "?snapshotId=" + page.snapshotId() + "&cursor=" + page.nextCursor();
        mvc.perform(get(old).header("Authorization", "Bearer fixture"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceSeq").value(2))
                .andExpect(jsonPath("$.items[0].status").value("QUEUED"));
        mvc.perform(get(old.replace("lab-" + user, "other")).header("Authorization", "Bearer fixture"))
                .andExpect(status().isNotFound());
        String current = mvc.perform(get(path).header("Authorization", "Bearer fixture"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceSeq").value(3))
                .andExpect(jsonPath("$.items[1].rawScore").value(2.5))
                .andReturn()
                .getResponse()
                .getContentAsString();
        var newer = store.read(current, GradeSourceController.Page.class);
        mvc.perform(get(path + "?snapshotId=" + newer.snapshotId() + "&cursor=" + page.nextCursor())
                        .header("Authorization", "Bearer fixture"))
                .andExpect(status().isBadRequest());
        assertFalse(current.contains("sourceCode") || current.contains("HIDDEN_MARKER"));
        store.db()
                .update(
                        "UPDATE grade_snapshot SET expires_at=clock_timestamp() WHERE snapshot_id=?",
                        page.snapshotId());
        mvc.perform(get(old).header("Authorization", "Bearer fixture")).andExpect(status().isNotFound());
    }

    @Test
    void batchFromConfigurationAppliesAllReceiptsThroughHttp() throws Exception {
        String source = "original-" + user;
        String target = "replacement-" + user;
        org.mockito.Mockito.doAnswer(call -> {
                    String config = call.getArgument(4) == null ? call.getArgument(3) : null;
                    return new Submission.Config(
                            config == null ? source : config,
                            "p1",
                            "v1",
                            config == null ? "old" : "new",
                            "cmp",
                            "C",
                            "digest",
                            "judge",
                            1000,
                            2000,
                            1024,
                            4,
                            true,
                            "grading",
                            null);
                })
                .when(peers)
                .config(any(), any(), any(), any(), any());
        for (String key : List.of("a", "b")) {
            UUID receipt = intake.accept(user, key, input).receiptId();
            results.finish(
                    claim(history.detail(user, receipt, null).submission().judgingRunId(), "WA", 1));
        }
        when(peers.current(any())).thenReturn(new Submission.Actor(true, admin, Set.of("ADMIN")));
        String body =
                store.json(java.util.Map.of("sourceConfigId", source, "evaluationConfigId", target, "reason", "fix"));
        String result = mvc.perform(post("/api/v1/admin/rejudge-batches")
                        .contentType("application/json")
                        .header("Idempotency-Key", "scope-rejudge-0001")
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID batch =
                UUID.fromString((String) store.read(result, java.util.Map.class).get("batchId"));
        for (var row : rejudges.preview(batch).differences()) results.finish(claim(row.runId(), "AC", 4));
        String url = "/api/v1/admin/rejudge-batches/" + batch;
        var etag = mvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PREVIEW_READY"))
                .andReturn()
                .getResponse()
                .getHeader("ETag");
        String bodyDecision =
                """
                {"decision":"APPROVE_APPLY","reason":"correction"}
                """;
        mvc.perform(post(url + "/decisions")
                        .contentType("application/json")
                        .content(bodyDecision)
                        .header("Idempotency-Key", "decision-retry-0001"))
                .andExpect(status().isPreconditionRequired());
        for (int retry = 0; retry < 2; retry++) {
            mvc.perform(post(url + "/decisions")
                            .contentType("application/json")
                            .content(bodyDecision)
                            .header("Idempotency-Key", "decision-retry-0001")
                            .header("If-Match", etag))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.state").value("APPLIED"));
        }

        assertEquals(
                2,
                history.list(user, all, 10, null).items().stream()
                        .filter(i -> i.resultVersion() == 2 && "AC".equals(i.verdict()))
                        .count());
    }

    @Test
    void correctionMustIncludeEveryAffectedReceiptAndRejectDrift() {
        String source = "source-" + user;
        String target = "target-" + user;
        org.mockito.Mockito.doAnswer(call -> {
                    String config = call.getArgument(4) == null ? call.getArgument(3) : null;
                    return new Submission.Config(
                            config == null ? source : config,
                            "p1",
                            "v1",
                            config == null ? "old" : "new",
                            "cmp",
                            "C",
                            "digest",
                            "judge",
                            1000,
                            2000,
                            1024,
                            4,
                            true,
                            "grading",
                            null);
                })
                .when(peers)
                .config(any(), any(), any(), any(), any());
        for (String key : List.of("a", "b")) {
            UUID receipt = intake.accept(user, key, input).receiptId();
            results.finish(
                    claim(history.detail(user, receipt, null).submission().judgingRunId(), "WA", 1));
        }
        var id = intake.accept(user, "a", input).receiptId();
        assertEquals(
                "FULL_SCOPE_REQUIRED",
                assertThrows(
                                Submission.Failure.class,
                                () -> rejudges.create(
                                        admin, "partial", new Submission.Rejudge(List.of(id), target, "fix")))
                        .getMessage());
        var request = new Submission.Rejudge(null, target, "fix", source);
        var batch = rejudges.create(admin, "all", request);
        var diffs = rejudges.preview(batch).differences();
        assertEquals(2, diffs.size());
        for (var diff : diffs) results.finish(claim(diff.runId(), "AC", 4));
        rejudges.preview(batch);
        intake.accept(user, "new", input);
        assertEquals(batch, rejudges.create(admin, "all", request));
        assertEquals(
                "STALE_PREVIEW",
                assertThrows(Submission.Failure.class, () -> rejudges.decide(admin, batch, true))
                        .getMessage());
        assertEquals(
                "SOURCE_NOT_READY",
                assertThrows(Submission.Failure.class, () -> rejudges.create(admin, "retry", request))
                        .getMessage());
    }

    final UUID user = UUID.randomUUID();
    final UUID admin = UUID.randomUUID();
    final Submission.Input input = new Submission.Input("v1", "C", "int main(){}", null);
    final Submission.Input lab = new Submission.Input("v1", "C", "int main(){}", "item");
    final History.Filter all = new History.Filter(null, null, null, null, null, null, null);

    @BeforeEach
    void setup() {
        when(peers.current(any())).thenReturn(new Submission.Actor(true, user, Set.of()));
        when(peers.config(any(), any(), any(), any(), any())).thenAnswer(call -> {
            String config = call.getArgument(4) == null ? call.getArgument(3) : null;
            return new Submission.Config(
                    config == null ? "cfg" : config,
                    "p1",
                    "v1",
                    "HIDDEN_MARKER",
                    "cmp",
                    call.getArgument(2),
                    "digest",
                    "judge",
                    1000,
                    2000,
                    1024,
                    4,
                    true,
                    "grading",
                    null);
        });
        when(peers.permit(any(), any(), any(), any())).thenAnswer(call -> admission(call.getArgument(2)));
    }

    Submission.Admission admission(UUID op) {
        return admission(op, new Submission.Scoring("PARTIAL", BigDecimal.TEN, List.of()));
    }

    Submission.Admission admission(UUID op, Submission.Scoring scoring) {
        return new Submission.Admission(
                op.toString(),
                user.toString(),
                op.toString(),
                "class",
                "lab",
                "item",
                "v1",
                "item1",
                "a1",
                "m1",
                "d1",
                Instant.parse("2020-01-01T00:00:00Z"),
                Instant.parse("2090-01-01T00:00:00Z"),
                Instant.parse("2091-01-01T00:00:00Z"),
                true,
                "grading",
                "v1",
                "HIDDEN_MARKER",
                "ai-v1",
                Instant.parse("2020-01-01T00:00:00Z"),
                scoring);
    }

    Submission.Completion claim(UUID run, String verdict, int count) {
        UUID attempt = UUID.randomUUID();
        store.db().update("UPDATE judging_run SET state='RUNNING' WHERE judging_run_id=?", run);
        store.db()
                .update(
                        """
                INSERT INTO judging_attempt(attempt_id,judging_run_id,attempt_no,lease_generation,expires_at,worker_id,state)
                VALUES (?,?,1,1,clock_timestamp()+interval '1 minute','worker','RUNNING')
                """,
                        attempt,
                        run);
        return new Submission.Completion(
                UUID.randomUUID(), run, attempt, 1, "worker", verdict, count, Set.of(), 10, 20, 30);
    }

    @Test
    void expiredThirdLeaseRefreshesLabSourceOnce() throws Exception {
        verifyLabRecovery(null);
    }

    @Test
    void retryableThirdFailureRefreshesLabSourceOnce() throws Exception {
        verifyLabRecovery("SANDBOX_UNAVAILABLE");
    }

    private GradeSourceController.Page readGradeSource(String path) throws Exception {
        String body = mvc.perform(get(path).header("Authorization", "Bearer fixture"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return store.read(body, GradeSourceController.Page.class);
    }

    private void verifyLabRecovery(String failure) throws Exception {
        String path = uniqueLab() + "/grade-source";
        reader("learning-service", "grade-source:read");
        configureWorker("lab-" + user, "HIDDEN_MARKER");
        var db = store.db();
        UUID receipt = intake.accept(user, "one", lab).receiptId();
        var before = readGradeSource(path);
        assertEquals("QUEUED", before.items().getFirst().status());
        UUID run = before.items().getFirst().judgingRunId();
        for (int i = 1; i <= 3; i++) {
            UUID attempt = db.queryForObject(
                    "SELECT (claim_attempt(?,?::text,'worker',130)).attempt_id", UUID.class, run, UUID.randomUUID());
            String code = i == 3 ? failure : null;
            if (code == null) db.update("UPDATE judging_attempt SET expires_at=now() WHERE attempt_id=?", attempt);
            assertEquals(true, db.queryForObject("SELECT recover_expired(?,?)", Boolean.class, attempt, code));
            assertFalse(db.queryForObject("SELECT recover_expired(?,?)", Boolean.class, attempt, code));
            if (i < 3) {
                assertEquals(before.snapshotId(), readGradeSource(path).snapshotId());
                db.update("UPDATE judging_run SET retry_at=now() WHERE judging_run_id=?", run);
            }
        }
        var after = readGradeSource(path);
        assertEquals(before.sourceSeq() + 1, after.sourceSeq());
        assertFalse(before.snapshotId().equals(after.snapshotId()));
        var row = after.items().getFirst();
        assertEquals("SYSTEM_ERROR", row.status());
        assertNull(row.rawScore());
        assertNull(row.resultVersion());
        assertEquals(
                List.of(after.sourceSeq()),
                db.queryForList(
                        """
                        SELECT source_seq FROM submission_outbox
                        WHERE receipt_id=? AND judging_run_id=? AND event_type='LabGradeSourceChanged'
                        """,
                        Long.class,
                        receipt,
                        run));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void upgradeV6AllowsRejudgeWithoutLeasingLegacyRun(boolean byConfig) {
        var db = store.db();
        String schema = "legacy_" + UUID.randomUUID().toString().replace("-", "");
        Flyway.configure()
                .dataSource(db.getDataSource())
                .schemas(schema)
                .defaultSchema(schema)
                .target("6")
                .load()
                .migrate();
        UUID id = UUID.randomUUID();
        db.update(
                "INSERT INTO " + schema + ".submission_request VALUES (?,?,?,'f',?,NULL,'COMMITTED',NULL)",
                id,
                id,
                id.toString(),
                id);
        db.update("INSERT INTO " + schema + ".code_snapshot VALUES (?,?,'v1','C','fixture')", id, id);
        String original = store.json(peers.config(null, null, null, "old", null));
        db.update("INSERT INTO " + schema + ".judging_config_version VALUES ('old',?::jsonb)", original);
        db.update(
                "INSERT INTO " + schema
                        + ".submission_receipt(receipt_id,user_id,code_snapshot_id,problem_id,problem_version_id,initial_config_id,context_snapshot,received_at,eligible_for_grade) VALUES (?,?,?,'p1','v1','old','{}',now(),false)",
                id,
                id,
                id);
        db.update(
                "INSERT INTO " + schema
                        + ".judging_run(judging_run_id,receipt_id,run_no,base_version,config_id,scoring_snapshot) VALUES (?,?,1,0,'old',?::jsonb)",
                id,
                id,
                store.json(new Submission.Scoring("ALL_OR_NOTHING", BigDecimal.TEN, List.of())));
        Flyway.configure()
                .dataSource(db.getDataSource())
                .schemas(schema)
                .defaultSchema(schema)
                .load()
                .migrate();
        var headers = worker("attempt:claim");
        var failure = assertThrows(Submission.Failure.class, () -> store.tx().executeWithoutResult(tx -> {
            db.execute("SET LOCAL search_path TO " + schema);
            attemptApi.claim(id, headers, "legacy-" + id, new AttemptController.Claim("alpha", "old-" + id));
        }));
        assertEquals(409, failure.status);
        assertEquals("MISSING_TEST_MANIFEST", failure.getMessage());
        configureWorker("fixed", "HIDDEN_MARKER");
        store.tx().executeWithoutResult(tx -> {
            db.execute("SET LOCAL search_path TO " + schema);
            assertEquals(
                    "MISSING_TEST_MANIFEST",
                    db.queryForObject(
                            "SELECT delivery_failure_code FROM judging_run WHERE state='SYSTEM_ERROR' AND raw_score IS NULL",
                            String.class));
            assertEquals(
                    true,
                    db.queryForObject("SELECT config=?::jsonb FROM judging_config_version", Boolean.class, original));
            assertNull(db.queryForObject("SELECT (claim_attempt(?,'legacy','worker',130)).attempt_id", UUID.class, id));
            assertEquals(0, db.queryForObject("SELECT count(*) FROM judging_attempt", Integer.class));
            var request = byConfig
                    ? new Submission.Rejudge(null, "fixed", "fix", "old")
                    : new Submission.Rejudge(List.of(id), "fixed", "fix");
            var batch = rejudges.create(admin, "upgrade", request);
            assertEquals(
                    1,
                    db.queryForObject(
                            """
                            SELECT count(*) FROM judging_run WHERE receipt_id=? AND rejudge_batch_id=?
                              AND run_no=2 AND config_id='fixed' AND state='QUEUED'
                            """,
                            Integer.class,
                            id,
                            batch));
        });
    }

    @Test
    void claimSeparatesHeaderFromClaimAndBindsBoth() {
        UUID run = queuedRun();
        var claim = new AttemptController.Claim("alpha", "c-" + user);
        var headers = worker("attempt:claim");
        String key = "key." + user;
        assertEquals(
                400,
                assertThrows(
                                Submission.Failure.class,
                                () -> attemptApi.claim(run, headers, "x", new AttemptController.Claim("alpha", "x")))
                        .status);
        var lease = attemptApi.claim(run, headers, key, claim);
        assertEquals(lease, attemptApi.claim(run, headers, key, claim));
        assertEquals(
                "CLAIM_CONFLICT",
                assertThrows(
                                Submission.Failure.class,
                                () -> attemptApi.claim(
                                        run, headers, key, new AttemptController.Claim("alpha", "different")))
                        .getMessage());
        assertEquals(
                "CLAIM_CONFLICT",
                assertThrows(Submission.Failure.class, () -> attemptApi.claim(run, headers, key + "x", claim))
                        .getMessage());
        assertEquals(
                1,
                store.db()
                        .queryForObject(
                                "SELECT count(*) FROM judging_attempt WHERE judging_run_id=?", Integer.class, run));
    }

    @Test
    void permanentFailureRecordsOnlyOneTerminalError() {
        UUID run = queuedRun();
        String key = user.toString();
        var lease = attemptApi.claim(run, worker("attempt:claim"), key, new AttemptController.Claim("alpha", key));
        var failure = new AttemptResults.Input(
                admin.toString(), "alpha", "suite", 1, "SYSTEM_ERROR", List.of(), "INVALID_RUNTIME", null, null, null);
        for (String state : List.of("RECORDED", "REPLAYED")) {
            var reply = attemptApi.result(run, lease.attemptId(), worker("attempt-result:write"), failure);
            assertEquals(state, reply.get("state"));
            assertEquals("SYSTEM_ERROR", reply.get("resultEffect"));
        }
        assertEquals(
                "SYSTEM_ERROR",
                store.db()
                        .queryForObject(
                                "SELECT state FROM judging_run WHERE judging_run_id=? AND retry_at IS NULL AND raw_score IS NULL",
                                String.class,
                                run));
    }

    @Test
    void upgradeExistingV1Schema() {
        String schema = "submission_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        var source = store.db().getDataSource();
        var v1 = Flyway.configure()
                .dataSource(source)
                .schemas(schema)
                .defaultSchema(schema)
                .target("1")
                .load();
        assertEquals(1, v1.migrate().migrationsExecuted);
        UUID op = UUID.randomUUID();
        store.db()
                .update(
                        "INSERT INTO " + schema
                                + ".submission_request(operation_id,user_id,request_key,fingerprint,receipt_id,state) VALUES (?,?,?, ?,?,'REGISTERING')",
                        op,
                        user,
                        "fixture",
                        "fixture",
                        UUID.randomUUID());
        var upgrade = Flyway.configure()
                .dataSource(source)
                .schemas(schema)
                .defaultSchema(schema)
                .load();
        assertEquals(8, upgrade.migrate().migrationsExecuted);
        assertEquals(0, upgrade.migrate().migrationsExecuted);
        assertEquals(
                op,
                store.db().queryForObject("SELECT operation_id FROM " + schema + ".submission_request", UUID.class));
    }

    @Test
    void verifiedProfileMustMatchPinnedMetadata() {
        var profiles = new RuntimeProfiles();
        var m = new RuntimeProfiles.Metadata(
                "problem",
                "v1",
                "suite",
                "cmp",
                "grade",
                "JAVA",
                1200,
                256,
                2,
                List.of("t1", "t2"),
                List.of("t1", "t2"));
        assertThrows(Submission.Failure.class, () -> profiles.resolve(m, null));
        var profile = new Submission.Profile(
                "exec",
                "JAVA",
                "suite",
                "cmp",
                "grade",
                "sha256:" + "0".repeat(64),
                "engine",
                "jdk21",
                List.of("javac"),
                List.of("java"),
                Instant.EPOCH,
                1200,
                4400,
                268435456,
                true);
        profiles.setProfiles(List.of(profile));
        var pinned = profiles.resolve(m, null);
        assertEquals("grade", pinned.gradingConfigId());
        assertEquals("exec", pinned.configId());
        assertEquals(4400, pinned.wallMs());
        assertEquals(pinned, profiles.resolve(m, "exec"));
        var mismatch = new RuntimeProfiles.Metadata(
                "problem",
                "v1",
                "suite",
                "cmp",
                "grade",
                "JAVA",
                1200,
                512,
                2,
                List.of("t1", "t2"),
                List.of("t1", "t2"));
        assertThrows(Submission.Failure.class, () -> profiles.resolve(mismatch, null));
        assertThrows(Submission.Failure.class, () -> profiles.resolve(m, "other"));
    }

    @Test
    void admissionBindsProblemVersion() {
        var op = UUID.randomUUID();
        var permit = admission(op);
        permit.validate(op, user, lab);
        assertThrows(
                Submission.Failure.class,
                () -> permit.validate(op, user, new Submission.Input("wrong", "C", "fixture", "item")));
    }

    @Test
    void persistedAdmissionPreservesSubtaskDecimalPrecision() {
        var scoring = new Submission.Scoring(
                "SUBTASK",
                BigDecimal.ONE,
                List.of(
                        new Submission.Group(
                                1, new BigDecimal("0.33333333333333333"), List.of("a")),
                        new Submission.Group(
                                2, new BigDecimal("0.33333333333333333"), List.of("b")),
                        new Submission.Group(
                                3, new BigDecimal("0.33333333333333334"), List.of("c", "d"))));
        org.mockito.Mockito.doAnswer(call -> admission(call.getArgument(2), scoring))
                .when(peers)
                .permit(any(), any(), any(), any());

        var receipt = intake.accept(user, "precise-subtask", lab);
        String stored = store.db()
                .queryForObject(
                        "SELECT admission FROM submission_request WHERE receipt_id=?",
                        String.class,
                        receipt.receiptId());
        var restored = store.read(stored, Submission.Admission.class);
        restored.scoring().validate(4);

        assertEquals(scoring, restored.scoring());
    }

    @Test
    void migrationReplayAndRollback() {
        var receipt = intake.accept(user, "one", input);
        assertEquals(0, flyway.migrate().migrationsExecuted);
        assertThrows(IllegalStateException.class, () -> store.tx().executeWithoutResult(status -> {
            store.db()
                    .update(
                            "UPDATE submission_request SET state='CANCELED_FINAL' WHERE receipt_id=?",
                            receipt.receiptId());
            throw new IllegalStateException();
        }));
        assertEquals(receipt, intake.accept(user, "one", input));
    }

    @Test
    void parallelRetryCreatesOneRun() throws Exception {
        try (var executor = Executors.newFixedThreadPool(4)) {
            var calls = java.util.stream.IntStream.range(0, 8)
                    .mapToObj(i -> executor.submit(() -> {
                        try {
                            return intake.accept(user, "same", input);
                        } catch (Submission.Failure error) {
                            assertEquals("OPERATION_IN_PROGRESS", error.getMessage());
                            return null;
                        }
                    }))
                    .toList();
            for (var call : calls) call.get();
        }
        var saved = intake.accept(user, "same", input);
        assertEquals(
                1,
                store.db()
                        .queryForObject(
                                """
                SELECT count(*) FROM submission_outbox e JOIN submission_receipt p USING(receipt_id)
                WHERE user_id=?
                """,
                                Integer.class,
                                user));
        assertEquals(
                "IDEMPOTENCY_MISMATCH",
                assertThrows(Submission.Failure.class, () -> intake.accept(user, "same", lab))
                        .getMessage());
        assertEquals(saved, intake.accept(user, "same", input));
    }

    @Test
    void timeoutBeforePendingReusesOperation() {
        doThrow(Submission.unavailable()).doNothing().when(peers).pending(any(), any(), any(), any());
        assertThrows(Submission.Failure.class, () -> intake.accept(user, "lab", lab));
        assertEquals(0, history.list(user, all, 10, null).items().size());
        var id = store.db()
                .queryForObject("SELECT receipt_id FROM submission_request WHERE user_id=?", UUID.class, user);
        assertEquals(id, intake.accept(user, "lab", lab).receiptId());
    }

    @Test
    void expiredPermitRollsBackSnapshotAndOutbox() {
        org.mockito.Mockito.doAnswer(call -> {
                    UUID op = call.getArgument(2);
                    var a = admission(op);
                    return new Submission.Admission(
                            op.toString(),
                            user.toString(),
                            a.admissionId(),
                            "class",
                            "lab",
                            "item",
                            "v1",
                            "item1",
                            "a1",
                            "m1",
                            "d1",
                            a.opensAt(),
                            a.deadlineAt(),
                            Instant.parse("2021-01-01T00:00:00Z"),
                            true,
                            "grading",
                            "v1",
                            "HIDDEN_MARKER",
                            "ai-v1",
                            Instant.parse("2020-01-01T00:00:00Z"),
                            a.scoring());
                })
                .when(peers)
                .permit(any(), any(), any(), any());
        assertEquals(
                "ADMISSION_EXPIRED",
                assertThrows(Submission.Failure.class, () -> intake.accept(user, "expired", lab))
                        .getMessage());
        assertEquals(
                "CANCELED_FINAL",
                store.db().queryForObject("SELECT state FROM submission_request WHERE user_id=?", String.class, user));
        assertEquals(
                0,
                store.db().queryForObject("SELECT count(*) FROM code_snapshot WHERE user_id=?", Integer.class, user));
        assertEquals(
                0,
                store.db()
                        .queryForObject(
                                """
                SELECT count(*) FROM submission_request JOIN submission_outbox USING(receipt_id) WHERE user_id=?
                """,
                                Integer.class,
                                user));
    }

    @Test
    void boundaries() {
        var permit = admission(UUID.randomUUID());
        assertEquals(true, permit.eligible(permit.opensAt()));
        assertEquals(true, permit.eligible(permit.deadlineAt()));
        assertFalse(permit.eligible(permit.deadlineAt().plusMillis(1)));
        assertThrows(
                Submission.Failure.class, () -> permit.eligible(permit.opensAt().minusMillis(1)));
        assertThrows(Submission.Failure.class, () -> permit.eligible(permit.expiresAt()));
    }

    @Test
    void filterAndCursorAreOwnerBound() {
        for (String language : List.of("JAVA", "C", "CPP", "PYTHON")) {
            when(peers.config(Peers.Purpose.PRACTICE, "v1", language, null, null))
                    .thenReturn(new Submission.Config(
                            language, "p1", "v1", "test", "cmp", language, "digest", "judge", 10, 20, 30, 4, true,
                            "grading", null));
            intake.accept(user, language, new Submission.Input("v1", language, "fixture", null));
        }
        var page = history.list(user, all, 2, null);
        var cursor = UUID.fromString(page.nextCursor());
        assertEquals(2, history.list(user, all, 2, cursor).items().size());
        assertThrows(Submission.Failure.class, () -> history.list(admin, all, 2, cursor));
        assertThrows(
                Submission.Failure.class,
                () -> history.list(user, new History.Filter("p2", null, null, null, null, null, null), 2, cursor));
    }

    @Test
    void endpointsProtectSnapshotAndAdmin() throws Exception {
        String response = mvc.perform(post("/api/v1/submissions")
                        .contentType("application/json")
                        .header("Idempotency-Key", "sample")
                        .content(store.json(input)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        var receipt = store.read(response, Submission.Receipt.class);
        String path = "/api/v1/submissions/" + receipt.receiptId();
        var item = history.detail(user, receipt.receiptId(), null).submission();
        results.finish(claim(item.judgingRunId(), "WA", 2));
        mvc.perform(get("/api/v1/submissions?verdict=WA"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].receiptId")
                        .value(receipt.receiptId().toString()))
                .andExpect(jsonPath("$.items[0].sourceCode").doesNotExist());
        String text = mvc.perform(get(path))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceCode").value(input.sourceCode()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertFalse(text.contains("HIDDEN_MARKER"));
        mvc.perform(get("/api/v1/admin/rejudge-batches/" + user)).andExpect(status().isForbidden());
        when(peers.current(any())).thenReturn(new Submission.Actor(true, admin, Set.of()));
        mvc.perform(get(path)).andExpect(status().isNotFound());
        when(peers.current(any())).thenThrow(new Submission.Failure(401, "UNAUTHORIZED"));
        mvc.perform(get(path))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void rejudgeOnlyChangesEffectiveVersionAfterApply() {
        UUID receipt = intake.accept(user, "lab", lab).receiptId();
        var first = claim(history.detail(user, receipt, null).submission().judgingRunId(), "WA", 1);
        results.finish(first);
        store.db()
                .update(
                        "UPDATE judging_attempt SET expires_at=clock_timestamp() WHERE attempt_id=?",
                        first.attemptId());
        results.finish(first);
        assertThrows(
                Submission.Failure.class,
                () -> results.finish(new Submission.Completion(
                        first.operationId(),
                        first.runId(),
                        first.attemptId(),
                        1,
                        "worker",
                        "AC",
                        4,
                        Set.of(),
                        10,
                        20,
                        30)));
        var request = new Submission.Rejudge(List.of(receipt), "corrected", "test correction");
        var canceled = rejudges.create(admin, "cancel", request);
        results.finish(claim(rejudges.preview(canceled).differences().getFirst().runId(), "AC", 4));
        rejudges.preview(canceled);
        rejudges.decide(admin, canceled, false);
        assertEquals(1, history.detail(user, receipt, null).submission().resultVersion());
        var batch = rejudges.create(admin, "apply", request);
        assertEquals(batch, rejudges.create(admin, "apply", request));
        results.finish(claim(rejudges.preview(batch).differences().getFirst().runId(), "WA", 3));
        assertThrows(Submission.Failure.class, () -> rejudges.decide(admin, batch, true));
        assertEquals("PREVIEW", rejudges.preview(batch).state());
        rejudges.decide(admin, batch, true);
        rejudges.decide(admin, batch, true);
        assertEquals(2, history.detail(user, receipt, null).submission().resultVersion());
        assertEquals(
                0,
                new BigDecimal("7.5")
                        .compareTo(
                                history.detail(user, receipt, null).submission().rawScore()));
        assertEquals(
                0,
                new BigDecimal("2.5")
                        .compareTo(history.detail(user, receipt, 1).submission().rawScore()));
    }

    @Test
    void q2RebuildAndReselectOnScoreOnlyChange() {
        var time = Instant.parse("2026-12-29T09:01:00Z");
        var first = new Submission.Candidate(UUID.randomUUID(), 41, time, BigDecimal.valueOf(8), 1);
        var second = new Submission.Candidate(UUID.randomUUID(), 42, time, BigDecimal.valueOf(16), 2);
        assertEquals(first, java.util.Collections.min(List.of(second, first)));
        var a = intake.accept(user, "a", lab).receiptId();
        var b = intake.accept(user, "b", lab).receiptId();
        store.db()
                .update(
                        "UPDATE submission_receipt SET received_at=? WHERE user_id=?",
                        java.sql.Timestamp.from(time),
                        user);
        results.finish(claim(history.detail(user, b, null).submission().judgingRunId(), "WA", 2));
        results.finish(claim(history.detail(user, a, null).submission().judgingRunId(), "WA", 2));
        assertEquals(a, store.best(user, "lab", "item").orElseThrow().receiptId());
        assertEquals(a, store.best(user, "lab", "item").orElseThrow().receiptId());
        var batch = rejudges.create(admin, "q2", new Submission.Rejudge(List.of(b), "corrected", "fix"));
        results.finish(claim(rejudges.preview(batch).differences().getFirst().runId(), "WA", 3));
        rejudges.preview(batch);
        rejudges.decide(admin, batch, true);
        assertEquals(b, store.best(user, "lab", "item").orElseThrow().receiptId());
    }

    @Test
    void stalePreviewCannotReplaceNewVersion() {
        var receipt = intake.accept(user, "one", input).receiptId();
        results.finish(claim(history.detail(user, receipt, null).submission().judgingRunId(), "AC", 4));
        var request = new Submission.Rejudge(List.of(receipt), "fixed", "correction");
        var first = rejudges.create(admin, "first", request);
        var second = rejudges.create(admin, "second", request);
        for (var batch : List.of(first, second)) {
            results.finish(
                    claim(rejudges.preview(batch).differences().getFirst().runId(), "WA", 3));
            rejudges.preview(batch);
        }
        rejudges.decide(admin, first, true);
        assertEquals(
                "STALE_PREVIEW",
                assertThrows(Submission.Failure.class, () -> rejudges.decide(admin, second, true))
                        .getMessage());
        assertEquals(2, history.detail(user, receipt, null).submission().resultVersion());
    }

    @Test
    void persistedSubtaskAndExpiredLease() {
        var groups = new Submission.Scoring(
                "SUBTASK",
                BigDecimal.TEN,
                List.of(
                        new Submission.Group(1, BigDecimal.ONE, List.of("a", "b")),
                        new Submission.Group(2, BigDecimal.valueOf(9), List.of("c", "d"))));
        org.mockito.Mockito.doAnswer(call -> {
                    UUID op = call.getArgument(2);
                    var a = admission(op);
                    return new Submission.Admission(
                            op.toString(),
                            user.toString(),
                            a.admissionId(),
                            "class",
                            "lab",
                            "item",
                            "v1",
                            "item1",
                            "a1",
                            "m1",
                            "d1",
                            a.opensAt(),
                            a.deadlineAt(),
                            a.expiresAt(),
                            true,
                            "grading",
                            "v1",
                            "HIDDEN_MARKER",
                            "ai-v1",
                            a.authorizedAt(),
                            groups);
                })
                .when(peers)
                .permit(any(), any(), any(), any());
        UUID id = intake.accept(user, "group", lab).receiptId();
        var attempt = claim(history.detail(user, id, null).submission().judgingRunId(), "WA", 2);
        results.finish(new Submission.Completion(
                UUID.randomUUID(), attempt.runId(), attempt.attemptId(), 1, "worker", "WA", 2, Set.of(1), 1, 1, 1));
        assertEquals(
                2,
                store.db()
                        .queryForObject(
                                "SELECT count(*) FROM judging_group_result WHERE judging_run_id=?",
                                Integer.class,
                                attempt.runId()));
        assertEquals(
                0,
                BigDecimal.ONE.compareTo(
                        history.detail(user, id, null).submission().rawScore()));
        var other = intake.accept(user, "late", input).receiptId();
        var expired = claim(history.detail(user, other, null).submission().judgingRunId(), "AC", 4);
        store.db()
                .update(
                        "UPDATE judging_attempt SET expires_at=clock_timestamp() WHERE attempt_id=?",
                        expired.attemptId());
        assertThrows(Submission.Failure.class, () -> results.finish(expired));
        assertNull(history.detail(user, other, null).submission().resultVersion());
    }

    @Test
    void technicalFailureIsNotAnEffectiveResultAndCanBeRejudged() {
        var receipt = intake.accept(user, "failed", input).receiptId();
        var run = history.detail(user, receipt, null).submission().judgingRunId();
        results.finish(claim(run, "SYSTEM_ERROR", 0));
        var failed = history.detail(user, receipt, null).submission();
        assertNull(failed.rawScore());
        assertNull(failed.resultVersion());
        assertEquals("SYSTEM_ERROR", failed.status());
        assertEquals(
                0,
                store.db()
                        .queryForObject(
                                "SELECT count(*) FROM submission_outbox WHERE receipt_id=? AND event_type='SubmissionResultEffective'",
                                Integer.class,
                                receipt));
        var batch = rejudges.create(admin, "restore", new Submission.Rejudge(List.of(receipt), "fixed", "infra"));
        results.finish(claim(rejudges.preview(batch).differences().getFirst().runId(), "AC", 4));
        rejudges.preview(batch);
        rejudges.decide(admin, batch, true);
        assertEquals(1, history.detail(user, receipt, null).submission().resultVersion());
        assertEquals(
                "COMPLETED", history.detail(user, receipt, null).submission().status());
        assertEquals(
                1,
                history.list(user, new History.Filter(null, null, null, "COMPLETED", null, null, null), 5, null)
                        .items()
                        .size());
    }

    @Test
    void labBatchMustWaitForReconciliationAndChangeSourceOnce() {
        var ids = List.of(
                intake.accept(user, "one", lab).receiptId(),
                intake.accept(user, "two", lab).receiptId());
        for (var id : ids)
            results.finish(claim(history.detail(user, id, null).submission().judgingRunId(), "WA", 1));
        var batch = rejudges.create(admin, "batch", new Submission.Rejudge(ids, "fixed", "correct test"));
        for (var diff : rejudges.preview(batch).differences()) results.finish(claim(diff.runId(), "WA", 3));
        rejudges.preview(batch);
        doThrow(new Submission.Failure(409, "RECONCILIATION_PENDING"))
                .doNothing()
                .when(peers)
                .requireResolved(any(), any(), any(), any());
        assertThrows(Submission.Failure.class, () -> rejudges.decide(admin, batch, true));
        for (var id : ids)
            assertEquals(1, history.detail(user, id, null).submission().resultVersion());
        rejudges.decide(admin, batch, true);
        assertEquals(
                1,
                store.db()
                        .queryForObject(
                                "SELECT count(*) FROM submission_outbox WHERE operation_id=? AND event_type='LabGradeSourceChanged'",
                                Integer.class,
                                batch));
        assertEquals(
                "APPLIED",
                store.db()
                        .queryForObject(
                                "SELECT state FROM lab_score_operation WHERE operation_id=?", String.class, batch));
    }

    @Test
    void frozenSourceAndCanceledBatch() {
        var receipt = intake.accept(user, "one", input).receiptId();
        var original = history.detail(user, receipt, null).submission().judgingRunId();
        results.finish(claim(original, "AC", 4));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> store.db()
                .update("UPDATE code_snapshot SET code_payload='changed' WHERE user_id=?", user));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> store.db()
                .update("UPDATE judging_run SET raw_score=0 WHERE judging_run_id=?", original));
        var batch = rejudges.create(admin, "cancel", new Submission.Rejudge(List.of(receipt), "corrected", "fix"));
        var delivery = claim(rejudges.preview(batch).differences().getFirst().runId(), "WA", 3);
        rejudges.decide(admin, batch, false);
        assertEquals(
                "BATCH_CLOSED",
                assertThrows(Submission.Failure.class, () -> results.finish(delivery))
                        .getMessage());
        assertEquals(original, history.detail(user, receipt, null).submission().judgingRunId());
    }

    @Test
    void latePracticeCannotBecomeClassScore() {
        org.mockito.Mockito.doAnswer(call -> {
                    UUID op = call.getArgument(2);
                    var a = admission(op);
                    return new Submission.Admission(
                            op.toString(),
                            user.toString(),
                            a.admissionId(),
                            "class",
                            "lab",
                            "item",
                            "v1",
                            "item1",
                            "a1",
                            "m1",
                            "d1",
                            a.opensAt(),
                            a.opensAt().plusSeconds(1),
                            a.expiresAt(),
                            true,
                            "grading",
                            "v1",
                            "HIDDEN_MARKER",
                            "ai-v1",
                            Instant.parse("2020-01-01T00:00:00Z"),
                            a.scoring());
                })
                .when(peers)
                .permit(any(), any(), any(), any());
        var receipt = intake.accept(user, "late", lab);
        assertFalse(receipt.eligibleForGrade());
        results.finish(claim(
                history.detail(user, receipt.receiptId(), null).submission().judgingRunId(), "AC", 4));
        assertEquals(
                "CANCELED_FINAL",
                store.db()
                        .queryForObject(
                                """
                SELECT o.state FROM lab_score_operation o JOIN submission_request q USING(operation_id)
                WHERE q.receipt_id=?
                """,
                                String.class,
                                receipt.receiptId()));
        assertEquals(java.util.Optional.empty(), store.best(user, "lab", "item"));
        assertEquals(receipt, intake.accept(user, "late", lab));
    }

    @Test
    void separateGroupsAndInfrastructureFailure() {
        var groups = new Submission.Scoring(
                "SUBTASK",
                BigDecimal.TEN,
                List.of(
                        new Submission.Group(1, BigDecimal.ONE, List.of("a", "b")),
                        new Submission.Group(2, BigDecimal.valueOf(9), List.of("c", "d"))));
        groups.validate(4);
        assertEquals(BigDecimal.ONE, groups.score("WA", 2, 4, Set.of(1)));
        assertThrows(Submission.Failure.class, () -> groups.score("WA", 2, 4, Set.of(1, 2)));
        assertNull(groups.score("SYSTEM_ERROR", 0, 4, Set.of()));
    }
}
