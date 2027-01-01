package com.codechallenge.problem.problem_service.management;

import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

final class PeerIdentity {
    private final RestClient http;
    private final JwtDecoder decoder;
    private final String secret;

    PeerIdentity(RestClient http, JwtDecoder decoder, String secret) {
        this.http = http;
        this.decoder = decoder;
        this.secret = secret;
    }

    void submission(HttpHeaders headers) {
        authorize(headers, "submission-service", "submission:config");
    }

    String worker(HttpHeaders headers) {
        var jwt = authorize(headers, "judging-service", "test-suite:read");
        String worker = jwt.getClaimAsString("workerId");
        if (worker == null || !worker.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")) throw ManagementError.denied();
        return worker;
    }

    private org.springframework.security.oauth2.jwt.Jwt authorize(HttpHeaders headers, String subject, String scope) {
        var auth = headers.get(HttpHeaders.AUTHORIZATION);
        if (auth == null || auth.size() != 1 || !auth.getFirst().matches("Bearer [^,\\s]+"))
            throw new ManagementError(401, "AUTHENTICATION_REQUIRED");
        try {
            var jwt = decoder.decode(auth.getFirst().substring(7));
            if (!subject.equals(jwt.getSubject())
                    || !List.of("problem-service").equals(jwt.getAudience())
                    || !scope.equals(jwt.getClaimAsString("scope"))
                    || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(Instant.now())) throw ManagementError.denied();
            return jwt;
        } catch (JwtException | IllegalArgumentException e) {
            throw new ManagementError(401, "INVALID_WORKLOAD_TOKEN");
        }
    }

    private record Grant(@com.fasterxml.jackson.annotation.JsonProperty("access_token") String token) {
        @Override
        public String toString() {
            return "Grant[redacted]";
        }
    }

    String token(String scope) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("scope", scope);
        try {
            var grant = http.post()
                    .uri("https://auth-service/internal/v1/token")
                    .headers(h -> h.setBasicAuth("problem-service", secret))
                    .body(form)
                    .retrieve()
                    .body(Grant.class);
            if (grant == null || grant.token() == null || grant.token().isBlank()) throw ManagementError.unavailable();
            return grant.token();
        } catch (RestClientException | IllegalStateException failure) {
            throw ManagementError.unavailable();
        }
    }
}
