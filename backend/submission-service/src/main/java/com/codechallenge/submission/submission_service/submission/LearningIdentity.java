package com.codechallenge.submission.submission_service.submission;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;

@Configuration(proxyBeanMethods = false)
class LearningIdentity {
    @Bean
    JwtDecoder learningDecoder(SslBundles bundles, LoadBalancerClient discovery) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .sslContext(bundles.getBundle("peer").createSslContext())
                .connectTimeout(Duration.ofSeconds(2))
                .build());
        factory.setReadTimeout(Duration.ofSeconds(4));
        var keys = new RestTemplate(factory);
        keys.getInterceptors().add(new LoadBalancerInterceptor(discovery));
        var decoder = NimbusJwtDecoder.withJwkSetUri("https://auth-service/internal/v1/jwks")
                .restOperations(keys)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer("auth-service"));
        return decoder;
    }

    static void requireReader(HttpHeaders headers, JwtDecoder decoder) {
        var values = headers.get(HttpHeaders.AUTHORIZATION);
        if (values == null || values.size() != 1 || !values.getFirst().matches("Bearer [^,\\s]+"))
            throw new Submission.Failure(401, "UNAUTHORIZED");
        try {
            var jwt = decoder.decode(values.getFirst().substring(7));
            if (!"learning-service".equals(jwt.getSubject())
                    || !List.of("submission-service").equals(jwt.getAudience())
                    || !"grade-source:read".equals(jwt.getClaimAsString("scope"))
                    || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(Instant.now())) throw new Submission.Failure(403, "FORBIDDEN");
        } catch (JwtException | IllegalArgumentException bad) {
            throw new Submission.Failure(401, "UNAUTHORIZED");
        }
    }
}
