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
    private final RuntimeProfiles profiles;
    private final jakarta.servlet.http.HttpServletRequest request;

    Peers(
            jakarta.servlet.http.HttpServletRequest incoming,
            RuntimeProfiles profiles,
            RestClient.Builder builder,
            SslBundles bundles,
            LoadBalancerClient discovery,
            @Value("${IDENTITY_SUBMISSION_SECRET:}") String secret) {
        this.request = incoming;
        this.profiles = profiles;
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
        return token(scope, false);
    }

    private String token(String scope, boolean delegated) {
        if (secret.isBlank() || secret.length() < 32) throw Submission.unavailable();
        var form = new LinkedMultiValueMap<String, String>();
        if (delegated) {
            String session = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (session == null || !session.startsWith("Bearer ")) throw Submission.unavailable();
            form.add("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange");
            form.add("subject_token", session.substring(7));
            form.add("subject_token_type", "urn:ietf:params:oauth:token-type:access_token");
            form.add("audience", "learning-service");
        } else form.add("grant_type", "client_credentials");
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

    enum Purpose {
        PRACTICE,
        LAB,
        REJUDGE
    }

    Submission.Config config(Purpose purpose, String version, String language, String selector, String suite) {
        boolean rejudge = purpose == Purpose.REJUDGE;
        var body = new java.util.HashMap<String, Object>();
        body.put("problemVersionId", version);
        body.put("language", language);
        body.put("purpose", purpose.name());
        if (suite != null) body.put("testSuiteVersionId", suite);
        if (rejudge) {
            var target = profiles.target(selector);
            body.put("testSuiteVersionId", target.testSuiteVersionId());
            body.put("comparatorVersionId", target.comparatorVersionId());
        }
        var metadata = call(
                "https://problem-service/internal/v1/problem/submission-configs/resolve",
                "submission:config",
                body,
                RuntimeProfiles.Metadata.class);
        if (!version.equals(metadata.problemVersionId())
                || !language.equals(metadata.language())
                || suite != null
                        && (!suite.equals(metadata.testSuiteVersionId())
                                || !selector.equals(metadata.gradingConfigId()))) throw Submission.unavailable();
        return profiles.resolve(metadata, rejudge ? selector : null);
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
                        "operationId",
                        operation,
                        "inputFingerprint",
                        fingerprint),
                Submission.Admission.class,
                input.labItemId(),
                operation);
    }

    private record Pending(UUID operationId, String labId, java.time.Instant registeredAt, String state) {}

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
                LEARNING + "/labs/{lab}/grade-operations/{op}",
                "grade-operation:register",
                Map.of("affectedReceiptIds", ids, "inputFingerprint", fingerprint),
                Pending.class,
                lab,
                operation);
        if (!operation.equals(result.operationId())
                || !lab.equals(result.labId())
                || result.registeredAt() == null
                || !("PENDING".equals(result.state()) || "RESOLVED".equals(result.state())))
            throw Submission.unavailable();
        return result.state();
    }

    private <T> T call(String url, String scope, Object body, Class<T> type, Object... args) {
        String bearer;
        try {
            bearer = token(scope, type == Submission.Admission.class);
        } catch (RestClientException e) {
            throw Submission.unavailable();
        }
        try {
            var result = (type == RuntimeProfiles.Metadata.class ? client.post() : client.put())
                    .uri(url, args)
                    .headers(h -> h.setBearerAuth(bearer))
                    .body(body)
                    .retrieve()
                    .body(type);
            if (result == null) throw Submission.unavailable();
            return result;
        } catch (RestClientResponseException e) {
            if (type == Submission.Admission.class && e.getStatusCode().value() == 401)
                throw new Submission.Failure(401, "UNAUTHORIZED");
            if (type == Submission.Admission.class && e.getStatusCode().value() == 404)
                throw new Submission.Failure(404, "LAB_NOT_FOUND");
            if (type == RuntimeProfiles.Metadata.class && e.getStatusCode().value() == 404)
                throw new Submission.Failure(404, "PROBLEM_NOT_FOUND");
            if (e.getStatusCode().value() == 422) throw Submission.invalid();
            if (e.getStatusCode().value() == 403) throw new Submission.Failure(403, "FORBIDDEN");
            if (e.getStatusCode().value() == 409) throw new Submission.Failure(409, "SOURCE_CHANGED");
            throw Submission.unavailable();
        } catch (RestClientException e) {
            throw Submission.unavailable();
        }
    }
}
