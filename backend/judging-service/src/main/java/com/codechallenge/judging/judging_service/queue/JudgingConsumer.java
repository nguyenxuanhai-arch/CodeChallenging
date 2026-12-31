package com.codechallenge.judging.judging_service.queue;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Set;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "judging.consumer.enabled", havingValue = "true")
class JudgingConsumer {
    private static final Set<String> FIELDS = Set.of(
            "eventId",
            "eventType",
            "producer",
            "schemaVersion",
            "occurredAt",
            "aggregateId",
            "aggregateRevision",
            "sourceChangeId",
            "operationId",
            "payload");
    private final ObjectMapper mapper = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final Delivery delivery;

    record Task(String eventId, String receiptId, String runId, String configId) {}

    interface Delivery {
        // Return only after a durable claim, source decision or durable retry has been recorded.
        void resolve(Task task, byte[] envelope);

        void quarantine(byte[] envelope);
    }

    JudgingConsumer(Delivery delivery) {
        this.delivery = delivery;
    }

    @RabbitListener(queues = "${judging.consumer.queue}", ackMode = "MANUAL", concurrency = "1")
    public void receive(Message message, Channel channel) throws IOException {
        byte[] body = message.getBody();
        Task task = decode(body);
        if (task == null) {
            delivery.quarantine(body);
        } else {
            delivery.resolve(task, body);
        }
        channel.basicAck(message.getMessageProperties().getDeliveryTag(), false);
    }

    private Task decode(byte[] body) {
        try {
            JsonNode event = mapper.readTree(body);
            if (event == null || !event.isObject()) return null;
            var keys = event.fieldNames();
            while (keys.hasNext()) {
                if (!FIELDS.contains(keys.next())) return null;
            }
            JsonNode payload = event.path("payload");
            if (!"JudgingRunRequested".equals(id(event, "eventType"))
                    || !"submission".equals(id(event, "producer"))
                    || !event.path("schemaVersion").isIntegralNumber()
                    || !event.path("schemaVersion").asText().equals("1")
                    || !event.path("aggregateRevision").isIntegralNumber()
                    || event.path("aggregateRevision").bigIntegerValue().signum() <= 0
                    || !payload.isObject()
                    || payload.size() != 3) return null;
            id(event, "aggregateId");
            id(event, "sourceChangeId");
            if (event.has("operationId")) id(event, "operationId");
            String timestamp = id(event, "occurredAt");
            if (!(timestamp.endsWith("Z") || timestamp.endsWith("z") || timestamp.endsWith("+00:00"))
                    || !OffsetDateTime.parse(timestamp).getOffset().equals(ZoneOffset.UTC)) return null;
            return new Task(
                    id(event, "eventId"),
                    id(payload, "receiptId"),
                    id(payload, "judgingRunId"),
                    id(payload, "configId"));
        } catch (IOException | DateTimeParseException | IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String id(JsonNode node, String field) {
        String value = node.path(field).textValue();
        if (value == null || value.isBlank()) throw new IllegalArgumentException();
        return value;
    }
}
