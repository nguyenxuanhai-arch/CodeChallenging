package com.codechallenge.judging.judging_service.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

@EnabledIfEnvironmentVariable(
        named = "SPRING_DATASOURCE_URL",
        matches = "jdbc:postgresql://(localhost|127[.]0[.]0[.]1):[0-9]+/judging_test")
class JudgingDeliveryTests {
    @Test
    void fingerprintNormalizesOnlyObjectOrder() {
        String first = JudgingDelivery.fingerprint("{\"a\":[1,2],\"b\":{\"x\":1,\"y\":2}}".getBytes());
        assertEquals(first, JudgingDelivery.fingerprint("{\"b\":{\"y\":2,\"x\":1},\"a\":[1,2]}".getBytes()));
        org.junit.jupiter.api.Assertions.assertNotEquals(
                first, JudgingDelivery.fingerprint("{\"a\":[2,1],\"b\":{\"x\":1,\"y\":2}}".getBytes()));
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> JudgingDelivery.fingerprint("{\"a\":1,\"a\":2}".getBytes()));
    }

    @Test
    void expiredPendingOwnerCanBeReplacedWithoutLosingClaimOrRetryCount() {
        var source = new DriverManagerDataSource(
                System.getenv("SPRING_DATASOURCE_URL"),
                System.getenv("SPRING_DATASOURCE_USERNAME"),
                System.getenv("SPRING_DATASOURCE_PASSWORD"));
        org.flywaydb.core.Flyway.configure().dataSource(source).load().migrate();
        var db = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var a = org.mockito.Mockito.spy(new AttemptClient(null, "a", "fixture"));
        var b = org.mockito.Mockito.spy(new AttemptClient(null, "b", "fixture"));
        org.mockito.Mockito.doThrow(new RestClientException("lost")).when(a).claim(eq("run"), any());
        org.mockito.Mockito.doThrow(new RestClientException("lost")).when(b).claim(eq("run"), any());
        var first = new JudgingDelivery(db, tx, a, null, l -> {});
        var second = new JudgingDelivery(db, tx, b, null, l -> {});
        String id = UUID.randomUUID().toString();
        var task = new JudgingConsumer.Task(id, "receipt", "run", "config");
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            first.resolve(task, "{}".getBytes());
            UUID key = db.queryForObject("SELECT claim_id FROM judging_delivery WHERE event_id=?", UUID.class, id);
            db.update("UPDATE judging_delivery SET due=now() WHERE event_id=?", id);
            second.retryDue();
            verify(b, times(0)).claim("run", key);
            db.update("UPDATE judging_delivery SET owner_until=now() WHERE event_id=?", id);
            second.retryDue();
            verify(b, times(1)).claim("run", key);
            assertEquals(
                    2,
                    db.queryForObject(
                            "SELECT failures FROM judging_delivery WHERE event_id=? AND worker_id='b'",
                            Integer.class,
                            id));
        });
    }

    @Test
    void retryRetainsClaimAndDuplicateDoesNotLaunchTwice() throws Exception {
        var source = new DriverManagerDataSource(
                System.getenv("SPRING_DATASOURCE_URL"),
                System.getenv("SPRING_DATASOURCE_USERNAME"),
                System.getenv("SPRING_DATASOURCE_PASSWORD"));
        org.flywaydb.core.Flyway.configure().dataSource(source).load().migrate();
        var db = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var client = org.mockito.Mockito.spy(new AttemptClient(null, "w-" + UUID.randomUUID(), "fixture"));
        var dlq = mock(JudgingQuarantine.class);
        var worker = mock(JudgingDelivery.Worker.class);
        var delivery = new JudgingDelivery(db, tx, client, dlq, worker);
        String id = UUID.randomUUID().toString();
        var task = new JudgingConsumer.Task(id, "receipt", "run", "config");
        var lease = new ObjectMapper()
                .createObjectNode()
                .put("workerId", client.worker)
                .put("receiptId", "receipt")
                .put("judgingRunId", "run")
                .put("attemptId", "a")
                .put("leaseGeneration", 1)
                .put("expiresAt", Instant.now().plusSeconds(80).toString());
        org.mockito.Mockito.doThrow(new RestClientException("unavailable"))
                .doReturn(lease)
                .when(client)
                .claim(eq("run"), any());
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            delivery.resolve(task, "{\"a\":1,\"b\":2}".getBytes());
            UUID key = db.queryForObject(
                    "SELECT claim_id FROM judging_delivery WHERE event_id=? AND failures=1", UUID.class, id);
            db.update("UPDATE judging_delivery SET due=now() WHERE event_id=?", id);
            delivery.retryDue();
            delivery.resolve(task, "{\"b\":2,\"a\":1}".getBytes());
            delivery.resolve(task, "{\"a\":2,\"b\":2}".getBytes());
            verify(client, times(2)).claim("run", key);
            org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> {
                delivery.handoff();
                delivery.handoff();
            });
            verify(worker, times(1)).accept(any());
            assertEquals(
                    1,
                    db.queryForObject(
                            "SELECT count(*) FROM judging_quarantine WHERE event_id=? AND published_at IS NULL",
                            Integer.class,
                            id));
            when(dlq.publish(any())).thenReturn(true);
            delivery.publishNotice();
            verify(dlq).publish(any());
        });
    }
}
