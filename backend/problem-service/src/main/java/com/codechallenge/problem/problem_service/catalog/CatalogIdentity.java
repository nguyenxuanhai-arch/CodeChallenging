package com.codechallenge.problem.problem_service.catalog;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Service
public class CatalogIdentity {
    private static final ObjectReader SESSION = new ObjectMapper().readerFor(Inspection.class);
    private final RestClient auth;
    private final String secret;

    private record Grant(@JsonProperty("access_token") String value) {
        @Override
        public String toString() {
            return "Grant[redacted]";
        }
    }

    public record Inspection(Boolean active, UUID sub, java.util.List<String> roles) {}

    CatalogIdentity(
            RestClient.Builder builder,
            SslBundles bundles,
            LoadBalancerClient discovery,
            @Value("${identity.problem-secret}") String secret,
            @Value("${catalog.cursor-secret}") String cursor) {
        if (secret.isBlank() || secret.length() < 32 || cursor.equals(secret))
            throw new IllegalArgumentException("Problem identity configuration invalid");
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

    UUID current(HttpHeaders headers) {
        Inspection result = inspect(headers);
        return result == null ? null : result.sub();
    }

    public Inspection inspect(HttpHeaders headers) {
        var values = headers.get(HttpHeaders.AUTHORIZATION);
        if (values == null) return null;
        if (values.size() != 1 || !values.getFirst().matches("Bearer [^,\\s]+")) throw CatalogError.unauthorized();
        String id = org.slf4j.MDC.get("requestId");
        if (id == null) id = UUID.randomUUID().toString();
        try {
            var request = new LinkedMultiValueMap<String, String>();
            request.add("grant_type", "client_credentials");
            request.add("scope", "session:inspect");
            var grant = auth.post()
                    .uri("/token")
                    .header("X-Request-ID", id)
                    .headers(h -> h.setBasicAuth("problem-service", secret))
                    .body(request)
                    .retrieve()
                    .body(Grant.class);
            if (grant == null || grant.value() == null || grant.value().isBlank()) throw CatalogError.unavailable();
            var form = new LinkedMultiValueMap<String, String>();
            form.add("token", values.getFirst().substring(7));
            var result = auth.post()
                    .uri("/introspect")
                    .header("X-Request-ID", id)
                    .headers(h -> h.setBearerAuth(grant.value()))
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            if (result == null) throw CatalogError.unavailable();
            if (result.has("act") || result.has("scope") || result.has("aud")) throw CatalogError.unauthorized();
            var session = SESSION.<Inspection>readValue(result);
            if (session == null || session.active() == null) throw CatalogError.unavailable();
            if (!session.active()) throw CatalogError.unauthorized();
            if (session.sub() == null) throw CatalogError.unavailable();
            return session;
        } catch (RestClientException | IllegalStateException | java.io.IOException e) {
            throw CatalogError.unavailable();
        }
    }
}
