package com.codechallenge.judging.judging_service.queue;

import com.codechallenge.judging.judging_service.execution.IsolateRuntime;
import com.codechallenge.judging.judging_service.execution.Judge;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
@ConditionalOnProperty(name = "judging.worker.execution-enabled", havingValue = "true")
class IsolateWorker implements JudgingDelivery.Worker {
    private final AttemptClient client;
    private final IsolateRuntime runtime;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;

    IsolateWorker(
            AttemptClient client, IsolateRuntime runtime, JdbcTemplate db, TransactionTemplate tx, ObjectMapper json) {
        this.client = client;
        this.runtime = runtime;
        this.db = db;
        this.tx = tx;
        this.json = json;
    }

    @Override
    public void accept(JsonNode lease) {
        var id = UUID.fromString(lease.required("attemptId").asText());
        long generation = lease.required("leaseGeneration").longValue();
        Instant expiry = Instant.parse(lease.required("expiresAt").asText());
        String payload = tx.execute(status -> prepareResult(lease, id, generation, expiry));
        if (payload == null) return;
        try {
            var reply = client.report(lease, json.readTree(payload));
            if (reply == null
                    || !List.of("RECORDED", "REPLAYED")
                            .contains(reply.path("state").asText())) {
                throw new IllegalStateException("Missing Submission result acknowledgement");
            }
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().value() != 409 || !leaseStale(failure)) throw failure;
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Invalid stored result", failure);
        }
        db.update(
                """
                UPDATE judging_worker_result SET delivered_at=clock_timestamp()
                WHERE attempt_id=? AND lease_generation=? AND worker_id=?
                """,
                id,
                generation,
                client.worker);
    }

    @Override
    public void replayExpired(JsonNode lease) {
        accept(lease);
    }

    @Scheduled(fixedDelayString = "${judging.worker.reconcile-ms:15000}")
    void reconcileSlot() {
        try {
            var attempt = runtime.abandonedAttempt();
            if (attempt == null) return;
            var leases = db.queryForList(
                    """
                    SELECT DISTINCT lease::text FROM judging_delivery
                    WHERE worker_id=? AND lease->>'attemptId'=?
                    """,
                    String.class,
                    client.worker,
                    attempt.toString());
            if (leases.size() != 1) return;
            var lease = json.readTree(leases.getFirst());
            if (Instant.parse(lease.required("expiresAt").asText()).isAfter(Instant.now())) return;
            try {
                client.executionConfig(lease);
            } catch (RestClientResponseException failure) {
                if (failure.getStatusCode().value() == 409 && leaseStale(failure)) runtime.recover(attempt);
                else throw failure;
            }
        } catch (IOException | RuntimeException failure) {
            LoggerFactory.getLogger(IsolateWorker.class).warn("Worker slot reconciliation deferred");
        }
    }

    private boolean leaseStale(RestClientResponseException failure) {
        try {
            return "LEASE_STALE"
                    .equals(json.readTree(failure.getResponseBodyAsString())
                            .path("code")
                            .asText());
        } catch (JsonProcessingException malformed) {
            return false;
        }
    }

    private String prepareResult(JsonNode lease, UUID id, long generation, Instant expiry) {
        if (expiry.isAfter(Instant.now())) {
            db.update(
                    """
                    INSERT INTO judging_worker_result(attempt_id,lease_generation,worker_id) VALUES (?,?,?)
                    ON CONFLICT DO NOTHING
                    """,
                    id,
                    generation,
                    client.worker);
        }
        var rows = db.query(
                """
                SELECT result::text AS body,delivered_at FROM judging_worker_result
                WHERE attempt_id=? AND lease_generation=? AND worker_id=? FOR UPDATE
                """,
                (rs, i) -> new Pending(rs.getString("body"), rs.getTimestamp("delivered_at") != null),
                id,
                generation,
                client.worker);
        if (rows.isEmpty() || rows.getFirst().delivered()) return null;
        if (rows.getFirst().payload() != null) return rows.getFirst().payload();
        if (!expiry.isAfter(Instant.now())) return null;
        String payload = execute(lease, id, expiry).toString();
        db.update(
                """
                UPDATE judging_worker_result SET result=?::jsonb
                WHERE attempt_id=? AND lease_generation=? AND worker_id=?
                """,
                payload,
                id,
                generation,
                client.worker);
        return payload;
    }

    private JsonNode execute(JsonNode lease, UUID id, Instant expiry) {
        try {
            var config = client.executionConfig(lease);
            var source = client.source(lease);
            var suite = client.tests(lease);
            for (String key : List.of("attemptId", "receiptId", "problemVersionId", "leaseGeneration", "language"))
                WorkerPlan.require(lease.required(key).equals(source.required(key)));
            var defaults = Judge.RUN;
            var limits = new Judge.Limits(
                    Math.multiplyExact(1000, lease.required("timeLimitMs").longValue()),
                    config.required("wallTimeLimitMs").longValue(),
                    lease.required("memoryLimitBytes").longValue(),
                    defaults.outputBytes(),
                    defaults.processes(),
                    defaults.tempBytes(),
                    defaults.openFiles());
            var plan = WorkerPlan.create(lease, config, suite, limits);
            var sandbox = runtime.open(
                    id,
                    WorkerPlan.string(lease, "language"),
                    WorkerPlan.string(lease, "runtimeVersionId"),
                    WorkerPlan.string(lease, "testSuiteVersionId"),
                    WorkerPlan.string(config, "engineRevision"),
                    new IsolateRuntime.PinnedCommands(
                            WorkerPlan.string(config, "toolchain"),
                            WorkerPlan.commands(config.required("compileArgs")),
                            WorkerPlan.commands(config.required("runArgs"))),
                    WorkerPlan.string(source, "sourceCode").getBytes(StandardCharsets.UTF_8));
            return plan.result(
                    json,
                    lease,
                    new Judge()
                            .execute(plan.plan(), sandbox, () -> expiry.toEpochMilli() - System.currentTimeMillis()));
        } catch (IsolateRuntime.SlotUnavailable waiting) {
            // Submission expires the original lease before this slot is reusable.
            throw new IllegalStateException("Worker slot awaits reconciliation", waiting);
        } catch (IOException failure) {
            return WorkerPlan.error(json, lease, "SANDBOX_UNAVAILABLE");
        } catch (RestClientException failure) {
            return WorkerPlan.error(json, lease, "DEPENDENCY_UNAVAILABLE");
        } catch (IllegalArgumentException | ArithmeticException failure) {
            return WorkerPlan.error(json, lease, "INVALID_EXECUTION_CONFIG");
        }
    }

    private record Pending(String payload, boolean delivered) {}
}
