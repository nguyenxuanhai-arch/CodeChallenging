package com.codechallenge.problem.problem_service.management;

import static com.codechallenge.problem.problem_service.management.ManagementError.denied;
import static com.codechallenge.problem.problem_service.management.ManagementError.require;
import static com.codechallenge.problem.problem_service.management.ManagementError.unavailable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@Component
class JudgingClient {
    private final RestClient http;
    private final PeerIdentity identity;

    @org.springframework.beans.factory.annotation.Autowired
    JudgingClient(
            RestClient.Builder builder,
            SslBundles bundles,
            LoadBalancerClient discovery,
            @Value("${identity.problem-secret}") String secret) {
        var factory = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder()
                .sslContext(bundles.getBundle("peer").createSslContext())
                .connectTimeout(Duration.ofSeconds(2))
                .build());
        factory.setReadTimeout(Duration.ofSeconds(15));
        var keys = new org.springframework.web.client.RestTemplate(factory);
        keys.getInterceptors().add(new LoadBalancerInterceptor(discovery));
        http = builder.requestFactory(factory)
                .requestInterceptor(new LoadBalancerInterceptor(discovery))
                .build();
        var decoder = org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withJwkSetUri(
                        "https://auth-service/internal/v1/jwks")
                .restOperations(keys)
                .build();
        decoder.setJwtValidator(
                org.springframework.security.oauth2.jwt.JwtValidators.createDefaultWithIssuer("auth-service"));
        identity = new PeerIdentity(http, decoder, secret);
    }

    JudgingClient(RestClient client, PeerIdentity identity) {
        this.http = client;
        this.identity = identity;
    }

    void submission(HttpHeaders headers) {
        identity.submission(headers);
    }

    String worker(HttpHeaders headers) {
        return identity.worker(headers);
    }

    record Verification(String reference, String runtime) {}

    Verification verify(ObjectNode request) {
        String judging = identity.token("test-suite:verify");
        JsonNode result;
        try {
            result = http.post()
                    .uri("https://judging-service/internal/v1/judging/test-suite-verifications")
                    .headers(h -> h.setBearerAuth(judging))
                    .header("Idempotency-Key", request.get("testSuiteVersionId").asText())
                    .body(request)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RuntimeException failure) {
            throw unavailable();
        }
        if (result == null
                || !result.isObject()
                || result.size() != 7
                || !result.path("verified").isBoolean()
                || !result.path("contentRevision").isIntegralNumber()
                || !result.path("contentRevision").canConvertToLong()) throw unavailable();
        for (String field : java.util.List.of("testSuiteVersionId", "problemVersionId", "referenceSolutionRef"))
            if (!request.get(field).asText().equals(result.path(field).textValue())) throw unavailable();
        if (request.path("contentRevision").longValue()
                != result.path("contentRevision").longValue()) throw unavailable();
        require(result.get("verified").booleanValue(), "TEST_SUITE_NOT_VERIFIED");
        String ref = result.path("verificationRef").textValue();
        String runtime = result.path("runtimeVersionId").textValue();
        if (ref == null
                || runtime == null
                || !ref.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")
                || !runtime.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")) throw unavailable();
        return new Verification(ref, runtime);
    }

    AttemptLease lease(String attempt, long generation, SuiteStore.Suite s, String worker) {
        String submission = identity.token("lease:inspect");
        JsonNode lease;
        try {
            lease = http.get()
                    .uri(
                            "https://submission-service/internal/v1/submission/judging-attempts/{attempt}/lease?leaseGeneration={g}&workerId={w}&testSuiteVersionId={s}",
                            attempt,
                            generation,
                            worker,
                            s.id())
                    .headers(h -> h.setBearerAuth(submission))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().value() == 409) throw new ManagementError(409, "LEASE_STALE");
            if (failure.getStatusCode().value() == 403
                    || failure.getStatusCode().value() == 404) throw denied();
            throw unavailable();
        } catch (RuntimeException failure) {
            throw unavailable();
        }
        var result = AttemptLease.decode(lease);
        result.check(attempt, generation, s, worker);
        return result;
    }
}
