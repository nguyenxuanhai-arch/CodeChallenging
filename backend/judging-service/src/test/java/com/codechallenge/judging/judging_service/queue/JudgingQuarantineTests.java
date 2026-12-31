package com.codechallenge.judging.judging_service.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

class JudgingQuarantineTests {
    @Test
    @EnabledIfEnvironmentVariable(named = "CC68_FIXTURE_PASSWORD", matches = ".+")
    void retryAfterMissingRouteSendsOnlyTheReference() throws Exception {
        var connection = new CachingConnectionFactory("127.0.0.1", 56768);
        connection.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        connection.setPublisherReturns(true);
        var admin = new RabbitAdmin(connection);
        String queue = "fixture-dlq-" + UUID.randomUUID();
        try {
            var publisher = new JudgingQuarantine(connection, queue);
            var notice = new JudgingQuarantine.Notice(UUID.randomUUID(), JudgingQuarantine.Reason.INVALID_EVENT);
            assertFalse(publisher.publish(notice));
            admin.declareQueue(new Queue(queue, true, false, false));
            assertTrue(publisher.publish(notice));
            var message = new RabbitTemplate(connection).receive(queue, 2000);
            assertNotNull(message);
            var payload = new ObjectMapper().readTree(message.getBody());
            assertEquals(2, payload.size());
            assertEquals(
                    notice.quarantineId().toString(),
                    payload.get("quarantineId").asText());
            assertEquals("INVALID_EVENT", payload.get("reason").asText());
        } finally {
            admin.deleteQueue(queue);
            connection.destroy();
        }
    }
}
