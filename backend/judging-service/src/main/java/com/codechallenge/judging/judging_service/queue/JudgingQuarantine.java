package com.codechallenge.judging.judging_service.queue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

// Publish only a reference to a durable quarantine record. Never forward the rejected body.
class JudgingQuarantine {
    enum Reason {
        INVALID_EVENT,
        CONFLICT,
        RETRIES_EXHAUSTED
    }

    record Notice(UUID quarantineId, Reason reason) {
        Notice {
            java.util.Objects.requireNonNull(quarantineId);
            java.util.Objects.requireNonNull(reason);
        }
    }

    private final RabbitTemplate publisher;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String queue;

    JudgingQuarantine(ConnectionFactory connection, String queue) {
        if (queue.isBlank() || !connection.isPublisherConfirms() || !connection.isPublisherReturns()) {
            throw new IllegalArgumentException("Require DLQ, correlated confirms and returns");
        }
        this.queue = queue;
        publisher = new RabbitTemplate(connection);
        publisher.setMandatory(true);
    }

    boolean publish(Notice notice) {
        var confirmation = new CorrelationData();
        try {
            var message = MessageBuilder.withBody(mapper.writeValueAsBytes(notice))
                    .setMessageId(notice.quarantineId().toString())
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .setContentType("application/json")
                    .build();
            publisher.send("", queue, message, confirmation);
            return confirmation.getFuture().get(5, TimeUnit.SECONDS).isAck() && confirmation.getReturned() == null;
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
