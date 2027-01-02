package com.codechallenge.learning.classroom;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;

@Component
class LabPeers {
    private final RestClient.Builder builder;
    private final SslBundles bundles;
    private final LoadBalancerClient discovery;
    private final String secret;
    private RestClient client;
    private JwtDecoder decoder;

    LabPeers(
            RestClient.Builder builder,
            SslBundles bundles,
            LoadBalancerClient discovery,
            @Value("${learning.identity-secret}") String secret) {
        this.builder = builder;
        this.bundles = bundles;
        this.discovery = discovery;
        this.secret = secret;
    }

    private synchronized RestClient http() {
        if (client == null) {
            var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                    .sslContext(bundles.getBundle("peer").createSslContext())
                    .connectTimeout(Duration.ofSeconds(2))
                    .build());
            factory.setReadTimeout(Duration.ofSeconds(4));
            var interceptor = new LoadBalancerInterceptor(discovery);
            client = builder.clone()
                    .requestFactory(factory)
                    .requestInterceptor(interceptor)
                    .build();
            var keys = new RestTemplate(factory);
            keys.getInterceptors().add(interceptor);
            var jwt = NimbusJwtDecoder.withJwkSetUri("https://auth-service/internal/v1/jwks")
                    .restOperations(keys)
                    .build();
            jwt.setJwtValidator(JwtValidators.createDefaultWithIssuer("auth-service"));
            decoder = jwt;
        }
        return client;
    }

    private String token(String scope, String session) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("scope", scope);
        if (session == null) form.add("grant_type", "client_credentials");
        else {
            form.add("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange");
            form.add("subject_token", session);
            form.add("subject_token_type", "urn:ietf:params:oauth:token-type:access_token");
            form.add("audience", "problem-service");
        }
        var grant = http().post()
                .uri("https://auth-service/internal/v1/token")
                .headers(h -> h.setBasicAuth("learning-service", secret))
                .body(form)
                .retrieve()
                .body(JsonNode.class);
        if (grant == null || !grant.path("access_token").isTextual())
            throw LabError.fail(503, "DEPENDENCY_UNAVAILABLE");
        return grant.get("access_token").asText();
    }

    private static String bearer(HttpHeaders headers) {
        var values = headers.get(HttpHeaders.AUTHORIZATION);
        if (values == null || values.size() != 1 || !values.getFirst().matches("Bearer [^,\\s]+"))
            throw LabError.fail(401, "AUTHENTICATION_REQUIRED");
        return values.getFirst().substring(7);
    }

    private Jwt verified(HttpHeaders headers) {
        String value = bearer(headers);
        http();
        try {
            var jwt = decoder.decode(value);
            if (!List.of("learning-service").equals(jwt.getAudience())
                    || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(Instant.now())) throw LabError.fail(401, "INVALID_TOKEN");
            return jwt;
        } catch (org.springframework.security.oauth2.jwt.JwtException failure) {
            throw LabError.fail(401, "INVALID_TOKEN");
        }
    }

    UUID delegated(HttpHeaders headers, String actor, String scope) {
        try {
            var jwt = verified(headers);
            if (!Map.of("sub", actor).equals(jwt.getClaim("act")) || !scope.equals(jwt.getClaimAsString("scope")))
                throw LabError.fail(403, "INVALID_SCOPE");
            var form = new LinkedMultiValueMap<String, String>();
            form.add("token", bearer(headers));
            var current = http().post()
                    .uri("https://auth-service/internal/v1/introspect")
                    .headers(h -> h.setBearerAuth(token("session:inspect", null)))
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            if (current == null) throw LabError.fail(503, "DEPENDENCY_UNAVAILABLE");
            if (!current.path("active").asBoolean()
                    || !jwt.getSubject().equals(current.path("sub").asText())
                    || !jwt.getClaimAsString("sid").equals(current.path("sid").asText()))
                throw LabError.fail(401, "SESSION_REVOKED");
            return UUID.fromString(jwt.getSubject());
        } catch (org.springframework.web.client.RestClientException failure) {
            throw LabError.fail(503, "DEPENDENCY_UNAVAILABLE");
        }
    }

    void workload(HttpHeaders headers, String scope) {
        var jwt = verified(headers);
        if (!"submission-service".equals(jwt.getSubject())
                || jwt.hasClaim("act")
                || !scope.equals(jwt.getClaimAsString("scope"))) throw LabError.fail(403, "INVALID_SCOPE");
    }

    JsonNode metadata(HttpHeaders headers, String version) {
        try {
            var body = http().get()
                    .uri("https://problem-service/internal/v1/problem/problem-versions/{v}/lab-metadata", version)
                    .headers(h -> h.setBearerAuth(token("lab:metadata:read", bearer(headers))))
                    .retrieve()
                    .body(JsonNode.class);
            if (body == null || !version.equals(body.path("problemVersionId").asText()))
                throw LabError.fail(503, "INVALID_PROBLEM_METADATA");
            return body;
        } catch (RestClientResponseException failure) {
            int status = failure.getStatusCode().value();
            throw LabError.fail(
                    status == 403 || status == 404 ? 422 : 503,
                    status == 403 || status == 404 ? "PROBLEM_VERSION_NOT_ASSIGNABLE" : "DEPENDENCY_UNAVAILABLE");
        } catch (org.springframework.web.client.RestClientException failure) {
            throw LabError.fail(503, "DEPENDENCY_UNAVAILABLE");
        }
    }
}
