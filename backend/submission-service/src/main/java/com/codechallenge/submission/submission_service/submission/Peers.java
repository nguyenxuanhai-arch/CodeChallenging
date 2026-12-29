package com.codechallenge.submission.submission_service.submission;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
class Peers {
    private static final String AUTH = "https://auth-service/internal/v1";
    private static final String LEARNING = "https://learning-service/internal/v1/learning";
    private final RestClient client;
    private final String secret;

    Peers(
            RestClient.Builder builder,
            SslBundles bundles,
            LoadBalancerClient discovery,
            @Value("${IDENTITY_SUBMISSION_SECRET:}") String secret) {
        this.secret = secret;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .sslContext(bundles.getBundle("peer").createSslContext())
                .connectTimeout(Duration.ofSeconds(2))
                .build());
        factory.setReadTimeout(Duration.ofSeconds(4));
        client = builder.requestInterceptor(new LoadBalancerInterceptor(discovery))
                .requestFactory(factory)
                .requestInterceptor((request, body, execution) -> {
                    String id = org.slf4j.MDC.get("requestId");
                    request.getHeaders()
                            .set("X-Request-ID", id == null ? UUID.randomUUID().toString() : id);
                    return execution.execute(request, body);
                })
                .build();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Grant(@JsonProperty("access_token") String token) {
        @Override
        public String toString() {
            return "Grant[redacted]";
        }
    }

    private String token(String scope) {
        if (secret.isBlank() || secret.length() < 32) throw Submission.unavailable();
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("scope", scope);
        var grant = client.post()
                .uri(AUTH + "/token")
                .headers(h -> h.setBasicAuth("submission-service", secret))
                .body(form)
                .retrieve()
                .body(Grant.class);
        if (grant == null || Submission.blank(grant.token())) throw Submission.unavailable();
        return grant.token();
    }

    Submission.Actor current(HttpHeaders headers) {
        var values = headers.get(HttpHeaders.AUTHORIZATION);
        if (values == null || values.size() != 1 || !values.getFirst().matches("Bearer [^,\\s]+"))
            throw new Submission.Failure(401, "UNAUTHORIZED");
        var form = new LinkedMultiValueMap<String, String>();
        form.add("token", values.getFirst().substring(7));
        try {
            var actor = client.post()
                    .uri(AUTH + "/introspect")
                    .headers(h -> h.setBearerAuth(token("session:inspect")))
                    .body(form)
                    .retrieve()
                    .body(Submission.Actor.class);
            if (actor == null) throw Submission.unavailable();
            if (!actor.active() || actor.sub() == null) throw new Submission.Failure(401, "UNAUTHORIZED");
            return actor;
        } catch (RestClientException e) {
            throw Submission.unavailable();
        }
    }

    Submission.Config config(UUID user, String version, String language, String configId, String admissionId) {
        var body = new java.util.HashMap<String, Object>();
        body.put("userId", user);
        body.put("problemVersionId", version);
        body.put("language", language);
        if (configId != null) body.put("configId", configId);
        if (admissionId != null) body.put("admissionId", admissionId);
        return call(
                "https://problem-service/internal/v1/problem/submission-configs/resolve",
                "submission:config",
                body,
                Submission.Config.class);
    }

    Submission.Admission permit(UUID user, Submission.Input input, UUID operation, String fingerprint) {
        return call(
                LEARNING + "/lab-items/{item}/admissions/{op}",
                "submission:admission",
                Map.of(
                        "userId",
                        user,
                        "problemVersionId",
                        input.problemVersionId(),
                        "language",
                        input.language(),
                        "fingerprint",
                        fingerprint),
                Submission.Admission.class,
                input.labItemId(),
                operation);
    }

    private record Pending(UUID operationId, String state) {}

    void pending(String lab, UUID operation, List<UUID> ids, String fingerprint) {
        if (!"PENDING".equals(register(lab, operation, ids, fingerprint)))
            throw new Submission.Failure(409, "OPERATION_CLOSED");
    }

    void requireResolved(String lab, UUID operation, List<UUID> ids, String fingerprint) {
        if (!"RESOLVED".equals(register(lab, operation, ids, fingerprint)))
            throw new Submission.Failure(409, "RECONCILIATION_PENDING");
    }

    private String register(String lab, UUID operation, List<UUID> ids, String fingerprint) {
        var result = call(
                LEARNING + "/labs/{lab}/score-operations/{op}",
                "submission:admission",
                Map.of("affectedReceiptIds", ids, "fingerprint", fingerprint),
                Pending.class,
                lab,
                operation);
        if (!operation.equals(result.operationId())) throw Submission.unavailable();
        return result.state();
    }

    private <T> T call(String url, String scope, Object body, Class<T> type, Object... args) {
        String bearer;
        try {
            bearer = token(scope);
        } catch (RestClientException e) {
            throw Submission.unavailable();
        }
        try {
            var result = client.put()
                    .uri(url, args)
                    .headers(h -> h.setBearerAuth(bearer))
                    .body(body)
                    .retrieve()
                    .body(type);
            if (result == null) throw Submission.unavailable();
            return result;
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 403) throw new Submission.Failure(403, "FORBIDDEN");
            if (e.getStatusCode().value() == 409) throw new Submission.Failure(409, "SOURCE_CHANGED");
            throw Submission.unavailable();
        } catch (RestClientException e) {
            throw Submission.unavailable();
        }
    }
}
