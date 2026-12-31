package com.codechallenge.submission.submission_service.submission;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "judging.relay.enabled", havingValue = "true")
class JudgingRelay {
    private static final int[] DELAYS = {5, 30, 120, 600, 1800};
    private final JdbcTemplate db;
    private final RabbitTemplate broker;
    private final String queue;
    private final ObjectMapper mapper = new ObjectMapper();

    JudgingRelay(JdbcTemplate db, ConnectionFactory connection, @Value("${judging.relay.queue}") String queue) {
        if (queue.isBlank() || !connection.isPublisherConfirms() || !connection.isPublisherReturns()) {
            throw new IllegalArgumentException("Require queue, correlated confirms and returns");
        }
        this.db = db;
        this.queue = queue;
        broker = new RabbitTemplate(connection);
        broker.setMandatory(true);
    }

    private record Event(UUID id, UUID token, int failures, Map<String, Object> body) {}

    @Scheduled(fixedDelayString = "${judging.relay.poll-ms:500}")
    void dispatch() {
        for (int i = 0; i < 50; i++) {
            var events = db.query(
                    """
                    WITH candidate AS (
                        SELECT event_id FROM submission_outbox
                        WHERE event_type='JudgingRunRequested' AND published_at IS NULL
                          AND EXISTS (SELECT 1 FROM judging_run r
                              WHERE r.judging_run_id=submission_outbox.judging_run_id AND r.state='QUEUED')
                          AND NOT EXISTS (SELECT 1 FROM judging_reconciliation q
                              WHERE q.judging_run_id=submission_outbox.judging_run_id)
                          AND delivery_failures <= 5 AND delivery_due <= clock_timestamp()
                        ORDER BY delivery_due,created_at LIMIT 1 FOR UPDATE SKIP LOCKED
                    )
                    UPDATE submission_outbox o SET delivery_token=gen_random_uuid(),
                        delivery_due=clock_timestamp()+interval '30 seconds'
                    FROM candidate c,judging_run r
                    WHERE o.event_id=c.event_id AND r.judging_run_id=o.judging_run_id
                    RETURNING o.*,r.config_id
                    """,
                    (rs, n) -> new Event(
                            rs.getObject("event_id", UUID.class),
                            rs.getObject("delivery_token", UUID.class),
                            rs.getInt("delivery_failures"),
                            Map.of(
                                    "eventId",
                                    rs.getString("event_id"),
                                    "eventType",
                                    "JudgingRunRequested",
                                    "schemaVersion",
                                    1,
                                    "producer",
                                    "submission",
                                    "occurredAt",
                                    rs.getTimestamp("created_at").toInstant().toString(),
                                    "aggregateId",
                                    rs.getString("judging_run_id"),
                                    "aggregateRevision",
                                    rs.getInt("dispatch_no"),
                                    "sourceChangeId",
                                    rs.getString("event_id"),
                                    "operationId",
                                    rs.getString("operation_id"),
                                    "payload",
                                    Map.of(
                                            "receiptId",
                                            rs.getString("receipt_id"),
                                            "judgingRunId",
                                            rs.getString("judging_run_id"),
                                            "configId",
                                            rs.getString("config_id")))));
            if (events.isEmpty()) return;
            Event event = events.getFirst();
            if (send(event)) {
                db.update(
                        """
                        UPDATE submission_outbox SET published_at=clock_timestamp(), delivery_token=NULL
                        WHERE event_id=? AND delivery_token=?
                        """,
                        event.id(),
                        event.token());
            } else {
                int delay = DELAYS[Math.min(event.failures(), DELAYS.length - 1)];
                db.update(
                        """
                        UPDATE submission_outbox SET delivery_token=NULL,delivery_failures=delivery_failures+1,
                            delivery_due=clock_timestamp()+? * interval '1 second'
                        WHERE event_id=? AND delivery_token=?
                        """,
                        delay * ThreadLocalRandom.current().nextDouble(1, 1.1),
                        event.id(),
                        event.token());
                return;
            }
        }
    }

    private boolean send(Event event) {
        var correlation = new CorrelationData(event.token().toString());
        try {
            var message = MessageBuilder.withBody(mapper.writeValueAsBytes(event.body()))
                    .setMessageId(event.id().toString())
                    .setContentType("application/json")
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .build();
            broker.send("", queue, message, correlation);
            return correlation.getFuture().get(5, TimeUnit.SECONDS).isAck() && correlation.getReturned() == null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (java.io.IOException
                | java.util.concurrent.ExecutionException
                | java.util.concurrent.TimeoutException
                | org.springframework.amqp.AmqpException failure) {
            return false;
        }
    }
}
