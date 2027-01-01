package com.codechallenge.judging.judging_service.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.codechallenge.judging.judging_service.execution.IsolateRuntime;
import com.codechallenge.judging.judging_service.execution.Judge;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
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

    @Autowired
    JdbcTemplate db;

    @Autowired
    TransactionTemplate tx;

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
        assertEquals(
                5000, client.executionConfig(lease).required("wallTimeLimitMs").intValue());
        var runtime = mock(IsolateRuntime.class);
        var sandbox = mock(Judge.Sandbox.class);
        when(runtime.open(any(), anyString(), anyString(), anyString(), anyString(), any(), any()))
                .thenThrow(IsolateRuntime.SlotUnavailable.class)
                .thenReturn(sandbox);
        when(sandbox.prepare(any())).thenReturn(Judge.Preparation.READY);
        when(sandbox.run(any(), any()))
                .thenReturn(new Judge.Run(new byte[] {'0'}, new Judge.Measurement(100, 5, 1024, 1, Set.of())));
        var executor = new IsolateWorker(client, runtime, db, tx, mapper);
        String attempt = lease.required("attemptId").asText();
        assertThrows(IllegalStateException.class, () -> executor.accept(lease));
        assertEquals(
                0,
                db.queryForObject(
                        "SELECT count(*) FROM judging_worker_result WHERE attempt_id=?::uuid", Integer.class, attempt));
        assertEquals(
                attempt, client.executionConfig(lease).required("attemptId").asText());
        executor.accept(lease);
        var body = mapper.readTree(db.queryForObject(
                "SELECT result::text FROM judging_worker_result WHERE attempt_id=?::uuid", String.class, attempt));
        assertEquals("PASS", body.required("tests").get(0).required("outcome").asText());
        assertEquals("REPLAYED", client.report(lease, body).required("state").asText());
        db.update("UPDATE judging_worker_result SET delivered_at=NULL WHERE attempt_id=?::uuid", attempt);
        executor.accept(lease);
        verify(sandbox, times(1)).run(any(), any());
        assertEquals(
                409,
                assertThrows(RestClientResponseException.class, () -> client.executionConfig(lease))
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                assertThrows(RestClientResponseException.class, () -> client.source(lease))
                        .getStatusCode()
                        .value());
    }
}
