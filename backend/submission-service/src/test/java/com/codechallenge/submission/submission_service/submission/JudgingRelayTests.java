package com.codechallenge.submission.submission_service.submission;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class JudgingRelayTests {
    @Test
    @EnabledIfEnvironmentVariable(named = "CC68_FIXTURE_PASSWORD", matches = ".+")
    void missingRouteThenReplay() {
        var source = new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:56468/postgres", "postgres", System.getenv("CC68_FIXTURE_PASSWORD"));
        var db = new JdbcTemplate(source);
        var connection = new CachingConnectionFactory("127.0.0.1", 56768);
        connection.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        connection.setPublisherReturns(true);
        var queue = "test-" + UUID.randomUUID();
        var admin = new RabbitAdmin(connection);
        try {
            new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(tx -> {
                tx.setRollbackOnly();
                UUID id = UUID.randomUUID();
                db.update(
                        "INSERT INTO submission_request VALUES (?,?,?, 'f',?,NULL,'COMMITTED',NULL)",
                        id,
                        id,
                        id.toString(),
                        id);
                db.update("INSERT INTO code_snapshot VALUES (?,?,'v','C','fixture')", id, id);
                db.update(
                        "INSERT INTO judging_config_version VALUES ('fixture','{\"execution\":{\"testCaseIds\":[\"t\"],\"mandatoryTestCaseIds\":[\"t\"]}}')");
                db.update(
                        """
                        INSERT INTO submission_receipt(receipt_id,user_id,code_snapshot_id,problem_id,problem_version_id,
                        initial_config_id,context_snapshot,received_at,eligible_for_grade)
                        VALUES (?,?,?,'p','v','fixture','{}',now(),false)
                        """,
                        id,
                        id,
                        id);
                db.update(
                        """
                        INSERT INTO judging_run(judging_run_id,receipt_id,run_no,base_version,config_id,scoring_snapshot)
                        VALUES (?,?,1,0,'fixture','{}')
                        """,
                        id,
                        id);
                db.update(
                        """
                        INSERT INTO submission_outbox(event_id,event_type,operation_id,receipt_id,judging_run_id)
                        VALUES (?,'JudgingRunRequested',?,?,?)
                        """,
                        id,
                        id,
                        id,
                        id);
                var relay = new JudgingRelay(db, connection, queue);
                relay.dispatch();
                assertEquals(
                        1,
                        db.queryForObject(
                                "SELECT delivery_failures FROM submission_outbox WHERE published_at IS NULL AND event_id=?",
                                Integer.class,
                                id));
                admin.declareQueue(new Queue(queue, true, false, false));
                db.update("UPDATE submission_outbox SET delivery_due=now() WHERE event_id=?", id);
                relay.dispatch();
                var template = new RabbitTemplate(connection);
                var message = template.receive(queue, 2000);
                assertNotNull(message);
                assertEquals(id.toString(), message.getMessageProperties().getMessageId());
                assertDoesNotThrow(() -> assertEquals(
                        "fixture",
                        new ObjectMapper()
                                .readTree(message.getBody())
                                .path("payload")
                                .path("configId")
                                .asText()));
                relay.dispatch();
                assertNull(template.receive(queue));
                var metrics = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
                var recovery = new JudgingRecovery(db, metrics, 60);
                db.update("UPDATE submission_outbox SET published_at=now()-interval '61 seconds' WHERE event_id=?", id);
                recovery.scan();
                assertEquals(1.0, metrics.get("judging.queued.stale").gauge().value());
                verifyRecovery(db, id, recovery);
                db.update("UPDATE submission_outbox SET delivery_due=now() WHERE judging_run_id=?", id);
                relay.dispatch();
                assertNull(template.receive(queue));
                assertEquals(
                        0.0,
                        metrics.get("judging.outbox.oldest.seconds").gauge().value());
                assertEquals(0.0, metrics.get("judging.queued.stale").gauge().value());
            });
        } finally {
            admin.deleteQueue(queue);
            connection.destroy();
        }
    }

    private void verifyRecovery(JdbcTemplate db, UUID run, JudgingRecovery recovery) {
        String claim = "SELECT (claim_attempt(?,?::text,?,130)).attempt_id";
        for (int generation = 1; generation <= 3; generation++) {
            UUID key = UUID.randomUUID();
            UUID attempt = db.queryForObject(claim, UUID.class, run, key, "A");
            assertNotNull(attempt);
            assertEquals(attempt, db.queryForObject(claim, UUID.class, run, key, "A"));
            assertNull(db.queryForObject(claim, UUID.class, run, UUID.randomUUID(), "B"));
            assertEquals(
                    generation,
                    db.queryForObject(
                            "SELECT lease_generation FROM judging_attempt WHERE attempt_id=?", Integer.class, attempt));
            db.update("UPDATE judging_attempt SET expires_at=now() WHERE attempt_id=?", attempt);
            recovery.scan();
            assertEquals(false, db.queryForObject("SELECT recover_expired(?)", Boolean.class, attempt));
            assertNull(db.queryForObject(claim, UUID.class, run, UUID.randomUUID(), "B"));
            db.update("UPDATE judging_run SET retry_at=now() WHERE judging_run_id=? AND state='QUEUED'", run);
        }
        assertEquals(
                "SYSTEM_ERROR",
                db.queryForObject(
                        "SELECT state FROM judging_run WHERE judging_run_id=? AND raw_score IS NULL",
                        String.class,
                        run));
        assertEquals(
                3,
                db.queryForObject("SELECT count(*) FROM submission_outbox WHERE judging_run_id=?", Integer.class, run));
    }
}
