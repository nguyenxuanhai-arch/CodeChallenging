package com.codechallenge.judging.judging_service.queue;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

class AttemptClient {
    private static final String RUNS = "https://submission-service/internal/v1/submission/judging-runs/";
    private final RestClient http;
    private final String secret;
    final String worker;

    AttemptClient(RestClient http, String worker, String secret) {
        if (worker.isBlank() || secret.isBlank()) throw new IllegalArgumentException("Missing worker credentials");
        this.http = http;
        this.worker = worker;
        this.secret = secret;
    }

    private String token(String scope) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("scope", scope);
        var response = http.post()
                .uri("https://auth-service/internal/v1/token")
                .headers(h -> h.setBasicAuth("judging-" + worker, secret))
                .body(form)
                .retrieve()
                .body(JsonNode.class);
        if (response == null || response.path("access_token").asText("").isBlank())
            throw new IllegalStateException("Missing workload grant");
        return response.get("access_token").asText();
    }

    JsonNode claim(String run, UUID key) {
        String auth = token("attempt:claim");
        return http.post()
                .uri(RUNS + "{run}/attempt-claims", run)
                .headers(h -> h.setBearerAuth(auth))
                .header("Idempotency-Key", key.toString())
                .body(Map.of("workerId", worker, "claimId", key))
                .retrieve()
                .body(JsonNode.class);
    }

    JsonNode executionConfig(JsonNode lease) {
        String auth = token("attempt-source:read");
        return http.get()
                .uri(
                        RUNS + "{run}/attempts/{attempt}/execution-config?leaseGeneration={generation}",
                        lease.required("judgingRunId").asText(),
                        lease.required("attemptId").asText(),
                        lease.required("leaseGeneration").asLong())
                .headers(h -> h.setBearerAuth(auth))
                .retrieve()
                .body(JsonNode.class);
    }

    JsonNode source(JsonNode lease) {
        String auth = token("attempt-source:read");
        return http.get()
                .uri(
                        RUNS + "{run}/attempts/{id}/source?leaseGeneration={generation}",
                        lease.get("judgingRunId").asText(),
                        lease.get("attemptId").asText(),
                        lease.get("leaseGeneration").asLong())
                .headers(h -> h.setBearerAuth(auth))
                .retrieve()
                .body(JsonNode.class);
    }

    JsonNode tests(JsonNode lease) {
        String auth = token("test-suite:read");
        return http.get()
                .uri(
                        "https://problem-service/internal/v1/problem/test-suites/{suite}/attempts/{attempt}?leaseGeneration={generation}",
                        lease.get("testSuiteVersionId").asText(),
                        lease.get("attemptId").asText(),
                        lease.get("leaseGeneration").asLong())
                .headers(h -> h.setBearerAuth(auth))
                .retrieve()
                .body(JsonNode.class);
    }

    JsonNode report(JsonNode lease, JsonNode result) {
        String auth = token("attempt-result:write");
        return http.put()
                .uri(
                        RUNS + "{run}/attempts/{id}/result",
                        lease.get("judgingRunId").asText(),
                        lease.get("attemptId").asText())
                .headers(h -> h.setBearerAuth(auth))
                .body(result)
                .retrieve()
                .body(JsonNode.class);
    }
}
