package com.codechallenge.judging.judging_service.queue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
@ConditionalOnProperty(name = "judging.consumer.enabled", havingValue = "true")
class JudgingDelivery implements JudgingConsumer.Delivery {
    // CC-77 must accept a lease idempotently before the handoff is marked complete.
    interface Worker {
        void accept(JsonNode lease);

        default void replayExpired(JsonNode lease) {}
    }

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final AttemptClient client;
    private final JudgingQuarantine dlq;
    private final Worker worker;
    private static final int[] DELAYS = {5, 30, 120, 600, 1800};

    JudgingDelivery(
            JdbcTemplate db, TransactionTemplate tx, AttemptClient client, JudgingQuarantine dlq, Worker worker) {
        this.db = db;
        this.tx = tx;
        this.client = client;
        this.dlq = dlq;
        this.worker = worker;
    }

    private static final ObjectMapper CANONICAL = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    static String fingerprint(byte[] envelope) {
        try {
            // Sort object keys recursively. JSON arrays retain their original order.
            return hash(CANONICAL.writeValueAsBytes(CANONICAL.readValue(envelope, Object.class)));
        } catch (java.io.IOException invalid) {
            throw new IllegalArgumentException("Invalid judging envelope", invalid);
        }
    }

    private static String hash(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Override
    public void quarantine(byte[] envelope) {
        reject(null, hash(envelope), JudgingQuarantine.Reason.INVALID_EVENT);
    }

    private void reject(String event, String fingerprint, JudgingQuarantine.Reason reason) {
        db.update(
                """
                INSERT INTO judging_quarantine(quarantine_id,event_id,fingerprint,reason)
                VALUES (?,?,?,?) ON CONFLICT (fingerprint,reason) DO NOTHING
                """,
                UUID.randomUUID(),
                event,
                fingerprint,
                reason.name());
    }

    @Override
    public void resolve(JudgingConsumer.Task task, byte[] envelope) {
        String fingerprint = fingerprint(envelope);
        db.update(
                """
                INSERT INTO judging_delivery(event_id,fingerprint,run_id,receipt_id,config_id,worker_id,claim_id,state,owner_until)
                VALUES (?,?,?,?,?,?,?,'PENDING',clock_timestamp()+interval '30 seconds') ON CONFLICT (event_id) DO NOTHING
                """,
                task.eventId(),
                fingerprint,
                task.runId(),
                task.receiptId(),
                task.configId(),
                client.worker,
                UUID.randomUUID());
        if (!fingerprint.equals(db.queryForObject(
                "SELECT fingerprint FROM judging_delivery WHERE event_id=?", String.class, task.eventId()))) {
            reject(task.eventId(), fingerprint, JudgingQuarantine.Reason.CONFLICT);
            return;
        }
        dispatch(task.eventId());
    }

    private record Job(
            String event, String fingerprint, String run, String receipt, UUID claim, UUID token, int failures) {}

    private void dispatch(String event) {
        var jobs = db.query(
                """
                UPDATE judging_delivery SET token=gen_random_uuid(),worker_id=?,
                    owner_until=clock_timestamp()+interval '30 seconds',due=clock_timestamp()+interval '30 seconds'
                WHERE event_id=? AND (worker_id=? OR owner_until<=clock_timestamp())
                    AND state='PENDING' AND due<=clock_timestamp()
                RETURNING event_id,fingerprint,run_id,receipt_id,claim_id,token,failures
                """,
                (r, i) -> new Job(
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getString(4),
                        r.getObject(5, UUID.class),
                        r.getObject(6, UUID.class),
                        r.getInt(7)),
                client.worker,
                event,
                client.worker);
        if (jobs.isEmpty()) return;
        var job = jobs.getFirst();
        JsonNode lease;
        try {
            // Reuse the original claim even on takeover. Submission serializes claims
            // and refuses a different worker if the earlier request committed.
            lease = client.claim(job.run(), job.claim());
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().value() == 409) {
                db.update(
                        "UPDATE judging_delivery SET state='DISMISSED' WHERE event_id=? AND token=?",
                        event,
                        job.token());
                return;
            }
            retry(
                    job,
                    failure.getStatusCode().is4xxClientError()
                            && failure.getStatusCode().value() != 429);
            return;
        } catch (RestClientException | IllegalStateException failure) {
            retry(job, false);
            return;
        }
        if (lease == null
                || !job.run().equals(lease.path("judgingRunId").asText())
                || !client.worker.equals(lease.path("workerId").asText())
                || !job.receipt().equals(lease.path("receiptId").asText())
                || lease.path("attemptId").asText("").isBlank()
                || lease.path("leaseGeneration").asLong() < 1
                || !lease.hasNonNull("expiresAt")) {
            retry(job, true);
            return;
        }
        db.update(
                "UPDATE judging_delivery SET state='CLAIMED',lease=?::jsonb,due=clock_timestamp() WHERE event_id=? AND token=?",
                lease.toString(),
                event,
                job.token());
    }

    private void retry(Job job, boolean permanent) {
        if (permanent || job.failures() >= DELAYS.length) {
            tx.executeWithoutResult(status -> {
                if (db.update(
                                "UPDATE judging_delivery SET state='QUARANTINED' WHERE event_id=? AND token=?",
                                job.event(),
                                job.token())
                        == 1)
                    reject(
                            job.event(),
                            job.fingerprint(),
                            permanent ? JudgingQuarantine.Reason.CONFLICT : JudgingQuarantine.Reason.RETRIES_EXHAUSTED);
            });
        } else
            db.update(
                    "UPDATE judging_delivery SET failures=failures+1,due=clock_timestamp()+? * interval '1 second' WHERE event_id=? AND token=?",
                    delay(job.failures()),
                    job.event(),
                    job.token());
    }

    private double delay(int failures) {
        return DELAYS[failures] * ThreadLocalRandom.current().nextDouble(1, 1.1);
    }

    @Scheduled(fixedDelay = 1000)
    void retryDue() {
        for (var event : db.queryForList(
                "SELECT event_id FROM judging_delivery WHERE (worker_id=? OR owner_until<=clock_timestamp()) AND state='PENDING' AND due<=clock_timestamp() ORDER BY due LIMIT 10",
                String.class,
                client.worker)) dispatch(event);
    }

    @Scheduled(fixedDelay = 1000)
    void handoff() throws java.io.IOException {
        var rows = db.queryForList(
                """
                UPDATE judging_delivery SET token=gen_random_uuid(),due=clock_timestamp()+interval '30 seconds'
                WHERE event_id=(SELECT event_id FROM judging_delivery WHERE worker_id=? AND state='CLAIMED'
                AND due<=clock_timestamp() ORDER BY due LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING lease::text AS body,token
                """,
                client.worker);
        if (rows.isEmpty()) return;
        var row = rows.getFirst();
        var lease = new ObjectMapper().readTree((String) row.get("body"));
        boolean valid = Instant.parse(lease.get("expiresAt").asText()).isAfter(Instant.now());
        if (valid) worker.accept(lease);
        else worker.replayExpired(lease);
        db.update(
                "UPDATE judging_delivery SET state=? WHERE token=?",
                valid ? "HANDED_OFF" : "DISMISSED",
                row.get("token"));
    }

    @Scheduled(fixedDelay = 1000)
    void publishNotice() {
        var rows = db.queryForList(
                """
                UPDATE judging_quarantine SET due=clock_timestamp()+interval '30 seconds'
                WHERE quarantine_id=(SELECT quarantine_id FROM judging_quarantine WHERE published_at IS NULL AND failures<=5
                AND due<=clock_timestamp() ORDER BY due LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING quarantine_id,reason,failures
                """);
        if (rows.isEmpty()) return;
        var row = rows.getFirst();
        UUID id = (UUID) row.get("quarantine_id");
        if (dlq.publish(new JudgingQuarantine.Notice(id, JudgingQuarantine.Reason.valueOf((String) row.get("reason")))))
            db.update("UPDATE judging_quarantine SET published_at=clock_timestamp() WHERE quarantine_id=?", id);
        else
            db.update(
                    "UPDATE judging_quarantine SET failures=failures+1,due=clock_timestamp()+? * interval '1 second' WHERE quarantine_id=?",
                    delay(Math.min((int) row.get("failures"), 4)),
                    id);
    }
}
