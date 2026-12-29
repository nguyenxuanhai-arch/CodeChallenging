package com.codechallenge.user.user_service.profile;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class ProfileIdentity {
    private final NimbusJwtDecoder decoder;
    private final RestClient auth;
    private final String secret;

    private record Grant(@JsonProperty("access_token") String accessToken) {}

    private record Inspection(Boolean active, UUID sub) {}

    ProfileIdentity(
            LoadBalancerClient discovery,
            @Value("${identity.user-secret}") String secret,
            RestClient.Builder clients,
            SslBundles bundles) {

        this.secret = secret;
        var http = HttpClient.newBuilder()
                .sslContext(bundles.getBundle("peer").createSslContext())
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(4));
        auth = clients.baseUrl("https://auth-service/internal/v1")
                .requestInterceptor((req, body, next) -> {
                    String id = org.slf4j.MDC.get("requestId");
                    if (id != null) req.getHeaders().set("X-Request-ID", id);
                    return next.execute(req, body);
                })
                .requestInterceptor(new LoadBalancerInterceptor(discovery))
                .requestFactory(factory)
                .build();
        var keys = new RestTemplate(factory);
        keys.getInterceptors().add(new LoadBalancerInterceptor(discovery));
        decoder = NimbusJwtDecoder.withJwkSetUri("https://auth-service/internal/v1/jwks")
                .restOperations(keys)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer("auth-service"));
    }

    private static String bearer(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.length() <= 7)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return authorization.substring(7);
    }

    void requireProvisioner(String authorization) {
        try {
            var jwt = decoder.decode(bearer(authorization));
            if (!"auth-service".equals(jwt.getSubject())
                    || !List.of("user-service").equals(jwt.getAudience())
                    || !"profile:create".equals(jwt.getClaimAsString("scope"))
                    || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(Instant.now()))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        } catch (JwtException | IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    UUID currentUser(String authorization) {
        var token = bearer(authorization);
        try {
            var form = new LinkedMultiValueMap<String, String>();
            form.add("grant_type", "client_credentials");
            form.add("scope", "session:inspect");
            var grant = auth.post()
                    .uri("/token")
                    .headers(h -> h.setBasicAuth("user-service", secret))
                    .body(form)
                    .retrieve()
                    .body(Grant.class);
            if (grant == null || grant.accessToken() == null)
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            var data = new LinkedMultiValueMap<String, String>();
            data.add("token", token);
            var result = auth.post()
                    .uri("/introspect")
                    .headers(h -> h.setBearerAuth(grant.accessToken()))
                    .body(data)
                    .retrieve()
                    .body(Inspection.class);
            if (result == null || result.active() == null)
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            if (!result.active()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
            if (result.sub() == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            return result.sub();
        } catch (RestClientException | IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
