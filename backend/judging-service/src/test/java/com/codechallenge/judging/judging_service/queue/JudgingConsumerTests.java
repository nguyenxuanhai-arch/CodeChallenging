package com.codechallenge.judging.judging_service.queue;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;

class JudgingConsumerTests {
    private final JudgingConsumer.Delivery delivery = mock(JudgingConsumer.Delivery.class);
    private final JudgingConsumer consumer = new JudgingConsumer(delivery);
    private final Channel channel = mock(Channel.class);

    private byte[] fixture() throws Exception {
        var mapper = new ObjectMapper();
        return mapper.writeValueAsBytes(
                mapper.readTree(Files.readString(Path.of("../contracts/fixtures/events-v1.json")))
                        .get(0));
    }

    @Test
    void acknowledgeOnlyAfterSourceDecision() throws Exception {
        var body = fixture();
        consumer.receive(new Message(body), channel);
        var order = inOrder(delivery, channel);
        order.verify(delivery)
                .resolve(
                        new JudgingConsumer.Task(
                                "evt-JudgingRunRequested",
                                "fixture-receiptId",
                                "fixture-judgingRunId",
                                "fixture-configId"),
                        body);
        order.verify(channel).basicAck(0, false);
    }

    @Test
    void unavailableSourceDoesNotLoseTask() throws Exception {
        doThrow(new IllegalStateException()).when(delivery).resolve(any(), any());
        var message = new Message(fixture());
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class, () -> consumer.receive(message, channel));
        verifyNoInteractions(channel);
    }

    @Test
    void failedQuarantineDoesNotAcknowledge() {
        byte[] body = new byte[] {0};
        doThrow(new IllegalStateException()).when(delivery).quarantine(body);
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class, () -> consumer.receive(new Message(body), channel));
        verifyNoInteractions(channel);
    }

    @Test
    void malformedOrUnsupportedGoesToQuarantineFirst() throws Exception {
        String event = new String(fixture(), java.nio.charset.StandardCharsets.UTF_8);
        for (String invalid : java.util.List.of(
                "{}",
                event.replace("submission", "learning"),
                event.replace("Version\":1", "Version\":2"),
                event.replace("\"configId\"", "\"secret\""),
                event + event)) {
            byte[] body = invalid.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            consumer.receive(new Message(body), channel);
            var order = inOrder(delivery, channel);
            order.verify(delivery).quarantine(body);
            order.verify(channel).basicAck(0, false);
            clearInvocations(delivery, channel);
        }
    }
}
