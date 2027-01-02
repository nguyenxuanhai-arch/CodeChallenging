package com.codechallenge.problem.problem_service.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.client.RestTemplate;

/** CC-141: metadata delegation and reading immutable versions assigned by Learning. */
@Component
public class LabAccess implements CatalogService.VersionAccess {
    private final RestClient.Builder builder;
    private final SslBundles bundles;
    private final LoadBalancerClient discovery;
    private final HttpServletRequest incoming;
    private final String secret;
    private RestClient client;
    private JwtDecoder decoder;

    public LabAccess(
            RestClient.Builder builder,
            SslBundles bundles,
            LoadBalancerClient discovery,
            HttpServletRequest incoming,
            @Value("${identity.problem-secret:}") String secret) {
        this.builder = builder;
        this.bundles = bundles;
        this.discovery = discovery;
        this.incoming = incoming;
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

    private String token(String scope, String source) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("scope", scope);
        if (source == null) form.add("grant_type", "client_credentials");
        else {
            if (!source.matches("Bearer [^,\\s]+")) throw CatalogError.unauthorized();
            form.add("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange");
            form.add("subject_token", source.substring(7));
            form.add("subject_token_type", "urn:ietf:params:oauth:token-type:access_token");
            form.add("audience", "learning-service");
        }
        var grant = http().post()
                .uri("https://auth-service/internal/v1/token")
                .headers(h -> h.setBasicAuth("problem-service", secret))
                .body(form)
                .retrieve()
                .body(JsonNode.class);
        if (grant == null || !grant.path("access_token").isTextual()) throw CatalogError.unavailable();
        return grant.get("access_token").asText();
    }

    public UUID instructor(HttpHeaders headers) {
        var values = headers.get(HttpHeaders.AUTHORIZATION);
        if (values == null || values.size() != 1 || !values.getFirst().matches("Bearer [^,\\s]+"))
            throw CatalogError.unauthorized();
        String value = values.getFirst().substring(7);
        try {
            http();
            Jwt jwt = decoder.decode(value);
            if (!List.of("problem-service").equals(jwt.getAudience())
                    || !Map.of("sub", "learning-service").equals(jwt.getClaim("act"))
                    || !"lab:metadata:read".equals(jwt.getClaimAsString("scope"))
                    || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(Instant.now())) throw CatalogError.unauthorized();
            var form = new LinkedMultiValueMap<String, String>();
            form.add("token", value);
            var actor = http().post()
                    .uri("https://auth-service/internal/v1/introspect")
                    .headers(h -> h.setBearerAuth(token("session:inspect", null)))
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            if (actor == null) throw CatalogError.unavailable();
            if (!actor.path("active").asBoolean()
                    || !jwt.getSubject().equals(actor.path("sub").asText())
                    || !jwt.getClaimAsString("sid").equals(actor.path("sid").asText()))
                throw CatalogError.unauthorized();
            boolean instructor = false;
            for (var role : actor.path("roles")) if (role.asText().equals("INSTRUCTOR")) instructor = true;
            if (!instructor) throw CatalogError.missing();
            return UUID.fromString(jwt.getSubject());
        } catch (org.springframework.security.oauth2.jwt.JwtException failure) {
            throw CatalogError.unauthorized();
        } catch (org.springframework.web.client.RestClientException failure) {
            throw CatalogError.unavailable();
        }
    }

    @Override
    public boolean permits(UUID user, String problem, String version) {
        String auth = incoming.getHeader(HttpHeaders.AUTHORIZATION);
        if (auth == null) return false;
        try {
            var result = http().get()
                    .uri("https://learning-service/internal/v1/learning/problem-versions/{v}/access", version)
                    .headers(h -> h.setBearerAuth(token("lab:version:read", auth)))
                    .retrieve()
                    .body(JsonNode.class);
            if (result == null || !result.path("allowed").isBoolean()) throw CatalogError.unavailable();
            return result.get("allowed").booleanValue();
        } catch (org.springframework.web.client.RestClientException failure) {
            throw CatalogError.unavailable();
        }
    }
}
