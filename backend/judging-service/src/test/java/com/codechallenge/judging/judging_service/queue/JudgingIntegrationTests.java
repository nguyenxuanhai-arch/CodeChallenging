package com.codechallenge.judging.judging_service.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.RestClientResponseException;

@SpringBootTest(
        properties = {
            "judging.consumer.enabled=true",
            "judging.consumer.queue=cc68.fixture.requests",
            "judging.consumer.dlq=cc68.fixture.rejected",
            "spring.rabbitmq.port=56768",
            "spring.cloud.discovery.client.simple.instances.auth-service[0].uri=https://127.0.0.1:58181",
            "spring.cloud.discovery.client.simple.instances.submission-service[0].uri=https://127.0.0.1:58184",
            "spring.cloud.discovery.client.simple.instances.problem-service[0].uri=https://127.0.0.1:58183"
        })
@EnabledIfEnvironmentVariable(named = "CC68_FIXTURE_RUN", matches = "[a-f0-9-]{36}")
@EnabledIfEnvironmentVariable(
        named = "SPRING_DATASOURCE_URL",
        matches = "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/judging_test")
class JudgingIntegrationTests {
    @MockitoBean
    JudgingDelivery.Worker worker;

    @Autowired
    AttemptClient client;

    @Autowired
    RabbitTemplate broker;

    @Test
    void registeredWorkerClaimsOnceReadsPinnedInputsAndReplaysResult() throws Exception {
        String run = System.getenv("CC68_FIXTURE_RUN");
        ObjectMapper mapper = new ObjectMapper();
        var event = mapper.createObjectNode()
                .put("eventType", "JudgingRunRequested")
                .put("schemaVersion", 1)
                .put("eventId", run)
                .put("producer", "submission")
                .put("aggregateRevision", 1)
                .put("aggregateId", run)
                .put("sourceChangeId", run)
                .put("operationId", run)
                .put("occurredAt", Instant.now().toString());
        event.putObject("payload")
                .put("receiptId", run)
                .put("judgingRunId", run)
                .put("configId", run);
        for (int i = 0; i < 2; i++) broker.convertAndSend("cc68.fixture.requests", mapper.writeValueAsBytes(event));
        var capture = ArgumentCaptor.forClass(JsonNode.class);
        verify(worker, timeout(25000)).accept(capture.capture());
        var lease = capture.getValue();
        assertEquals(run, lease.get("judgingRunId").asText());
        assertEquals("int main(){}", client.source(lease).get("sourceCode").asText());
        var cases = client.tests(lease).get("cases");
        assertEquals(1, cases.size());
        var body = mapper.createObjectNode()
                .put("operationId", UUID.randomUUID().toString())
                .put("workerId", client.worker)
                .put("testSuiteVersionId", lease.get("testSuiteVersionId").asText())
                .put("leaseGeneration", lease.get("leaseGeneration").asLong())
                .put("outcome", "JUDGED");
        body.putArray("tests")
                .addObject()
                .put("testCaseId", cases.get(0).get("testCaseId").asText())
                .put("outcome", "PASS");
        assertEquals("RECORDED", client.report(lease, body).get("state").asText());
        assertEquals("REPLAYED", client.report(lease, body).get("state").asText());
        assertEquals(
                409,
                assertThrows(RestClientResponseException.class, () -> client.source(lease))
                        .getStatusCode()
                        .value());
    }
}
