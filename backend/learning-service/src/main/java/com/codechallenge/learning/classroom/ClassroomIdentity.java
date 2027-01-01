package com.codechallenge.learning.classroom;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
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

@Component
class ClassroomIdentity {
    private final RestClient auth;
    private final String secret;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Actor(
            Boolean active,
            UUID sub,
            List<String> roles,
            JsonNode act,
            JsonNode aud,
            JsonNode scope,
            JsonNode sid,
            JsonNode exp) {
        boolean instructor() {
            return roles != null && roles.contains("INSTRUCTOR");
        }

        boolean userSession() {
            return act == null && aud == null && scope == null && sid == null && exp == null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Grant(@JsonProperty("access_token") String token) {
        @Override
        public String toString() {
            return "Grant[redacted]";
        }
    }

    private record Account(Boolean active) {}

    ClassroomIdentity(
            RestClient.Builder builder,
            SslBundles bundles,
            LoadBalancerClient discovery,
            @Value("${learning.identity-secret}") String secret) {
        if (secret.isBlank() || secret.length() < 32) {
            throw new IllegalArgumentException("Learning workload credential is required");
        }
        this.secret = secret;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .sslContext(bundles.getBundle("peer").createSslContext())
                .connectTimeout(Duration.ofSeconds(2))
                .build());
        factory.setReadTimeout(Duration.ofSeconds(4));
        auth = builder.baseUrl("https://auth-service/internal/v1")
                .requestInterceptor(new LoadBalancerInterceptor(discovery))
                .requestFactory(factory)
                .build();
    }

    Actor current(HttpHeaders headers) {
        var values = headers.get(HttpHeaders.AUTHORIZATION);
        if (values == null || values.size() != 1 || !values.getFirst().matches("Bearer [^,\\s]+")) {
            throw ClassroomError.unauthorized();
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("token", values.getFirst().substring(7));
        try {
            var actor = auth.post()
                    .uri("/introspect")
                    .headers(h -> h.setBearerAuth(token("session:inspect")))
                    .body(form)
                    .retrieve()
                    .body(Actor.class);
            if (actor == null || actor.active() == null) throw ClassroomError.unavailable();
            if (!actor.active()) throw ClassroomError.unauthorized();
            if (!actor.userSession()) throw ClassroomError.unauthorized();
            if (actor.sub() == null || actor.roles() == null) throw ClassroomError.unavailable();
            return actor;
        } catch (RestClientException ex) {
            throw ClassroomError.unavailable();
        }
    }

    void requireActiveAccount(UUID user) {
        try {
            var account = auth.get()
                    .uri("/accounts/{userId}/classroom-eligibility", user)
                    .headers(h -> h.setBearerAuth(token("classroom:account:inspect")))
                    .retrieve()
                    .body(Account.class);
            if (account == null || account.active() == null) throw ClassroomError.unavailable();
            if (!account.active()) throw ClassroomError.missing();
        } catch (RestClientException ex) {
            throw ClassroomError.unavailable();
        }
    }

    private String token(String scope) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("scope", scope);
        var grant = auth.post()
                .uri("/token")
                .headers(h -> h.setBasicAuth("learning-service", secret))
                .body(form)
                .retrieve()
                .body(Grant.class);
        if (grant == null || grant.token() == null || grant.token().isBlank()) throw ClassroomError.unavailable();
        return grant.token();
    }
}
