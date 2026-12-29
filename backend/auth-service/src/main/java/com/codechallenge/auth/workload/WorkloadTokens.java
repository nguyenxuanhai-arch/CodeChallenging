package com.codechallenge.auth.workload;

import com.codechallenge.auth.error.AuthError;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

@Component
public class WorkloadTokens {
    static final int TTL = 60;
    private final RSAKey key;
    private final NimbusJwtEncoder encoder;
    private final NimbusJwtDecoder decoder;

    public WorkloadTokens() throws JOSEException {
        key = new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
        decoder = NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer("auth-service"));
    }

    Map<String, Object> publicKeys() {
        return new JWKSet(key.toPublicJWK()).toJSONObject();
    }

    public String profileGrant() {
        return issue("auth-service", "user-service", "profile:create");
    }

    String gradeSourceGrant() {
        return issue("learning-service", "submission-service", "grade-source:read");
    }

    String submissionGrant(String scope) {
        String audience = "submission:config".equals(scope) ? "problem-service" : "learning-service";
        return issue("submission-service", audience, scope);
    }

    String introspectionGrant(String client) {
        return issue(client, "auth-service", "session:inspect");
    }

    private String issue(String subject, String audience, String scope) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .issuer("auth-service")
                .subject(subject)
                .audience(List.of(audience))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(TTL))
                .id(UUID.randomUUID().toString())
                .claim("scope", scope)
                .build();
        var header =
                JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    void requireInspector(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) throw AuthError.denied();
        try {
            var jwt = decoder.decode(authorization.substring(7));
            if (!List.of("user-service", "api-gateway", "problem-service", "submission-service")
                            .contains(jwt.getSubject())
                    || !List.of("auth-service").equals(jwt.getAudience())
                    || !"session:inspect".equals(jwt.getClaimAsString("scope"))
                    || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(Instant.now())) throw AuthError.denied();
        } catch (JwtException | IllegalArgumentException ex) {
            throw AuthError.denied();
        }
    }
}
