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
    private static final List<String> SESSION_INSPECTORS =
            List.of("user-service", "api-gateway", "problem-service", "submission-service", "learning-service");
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

    String grant(String client, String scope) {
        if (client.startsWith("judging-")) {
            if ("attempt:claim".equals(scope)
                    || "attempt-source:read".equals(scope)
                    || "attempt-result:write".equals(scope)) {
                return issue("judging-service", "submission-service", scope, client);
            }
            if ("test-suite:read".equals(scope)) {
                return issue("judging-service", "problem-service", scope, client);
            }
        } else if ("session:inspect".equals(scope) && SESSION_INSPECTORS.contains(client)) {
            return issue(client, "auth-service", scope);
        } else if ("submission-service".equals(client)) {
            if ("submission:config".equals(scope)) return issue(client, "problem-service", scope);
            if ("grade-operation:register".equals(scope)) return issue(client, "learning-service", scope);

        } else if ("learning-service".equals(client)) {
            if ("grade-source:read".equals(scope)) return issue(client, "submission-service", scope);
            if ("classroom:account:inspect".equals(scope)) return issue(client, "auth-service", scope);
        } else if ("problem-service".equals(client)) {
            if ("lease:inspect".equals(scope)) return issue(client, "submission-service", scope);
            if ("test-suite:verify".equals(scope)) return issue(client, "judging-service", scope);
        }
        throw new AuthError(403, "INVALID_SCOPE");
    }

    String delegate(com.codechallenge.auth.session.domain.Principal principal, Instant accessExpiry) {
        return delegate(principal, accessExpiry, "submission-service", "learning-service", "submission:admission");
    }

    static boolean delegationAllowed(String client, String audience, String scope) {
        return ("submission-service".equals(client)
                        && "learning-service".equals(audience)
                        && "submission:admission".equals(scope))
                || ("learning-service".equals(client)
                        && "problem-service".equals(audience)
                        && "lab:metadata:read".equals(scope))
                || ("problem-service".equals(client)
                        && "learning-service".equals(audience)
                        && "lab:version:read".equals(scope));
    }

    String delegate(
            com.codechallenge.auth.session.domain.Principal principal,
            Instant accessExpiry,
            String client,
            String audience,
            String scope) {
        if (!delegationAllowed(client, audience, scope)) throw AuthError.denied();
        Instant now = Instant.now();
        Instant expires = accessExpiry.isBefore(now.plusSeconds(TTL)) ? accessExpiry : now.plusSeconds(TTL);
        if (!expires.isAfter(now)) throw AuthError.denied();
        var claims = JwtClaimsSet.builder()
                .issuer("auth-service")
                .subject(principal.user().toString())
                .audience(List.of(audience))
                .issuedAt(now)
                .expiresAt(expires)
                .id(UUID.randomUUID().toString())
                .claim("scope", scope)
                .claim("act", Map.of("sub", client))
                .claim("sid", principal.session().toString())
                .build();
        return encoder.encode(JwtEncoderParameters.from(
                        JwsHeader.with(SignatureAlgorithm.RS256)
                                .keyId(key.getKeyID())
                                .build(),
                        claims))
                .getTokenValue();
    }

    org.springframework.security.oauth2.jwt.Jwt delegation(String value) {
        try {
            var jwt = decoder.decode(value);
            Map<String, Object> actor = jwt.getClaim("act");
            if (actor == null
                    || actor.size() != 1
                    || jwt.getAudience().size() != 1
                    || !delegationAllowed(
                            String.valueOf(actor.get("sub")),
                            jwt.getAudience().getFirst(),
                            jwt.getClaimAsString("scope"))
                    || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(Instant.now())) throw AuthError.denied();
            UUID.fromString(jwt.getSubject());
            UUID.fromString(jwt.getClaimAsString("sid"));
            return jwt;
        } catch (JwtException | IllegalArgumentException ex) {
            throw AuthError.denied();
        }
    }

    void requireLearningInspector(String authorization) {
        requireAuthScope(authorization, List.of("learning-service"), "session:inspect");
    }

    void requireDelegationInspector(String authorization, String audience) {
        requireAuthScope(authorization, List.of(audience), "session:inspect");
    }

    private String issue(String subject, String audience, String scope) {
        return issue(subject, audience, scope, subject);
    }

    private String issue(String subject, String audience, String scope, String client) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .issuer("auth-service")
                .subject(subject)
                .audience(List.of(audience))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(TTL))
                .id(UUID.randomUUID().toString())
                .claim("scope", scope);
        if ("judging-service".equals(subject)) {
            claims.claim("client_id", client).claim("workerId", client.substring("judging-".length()));
        }
        var header =
                JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    void requireInspector(String authorization) {
        requireAuthScope(authorization, SESSION_INSPECTORS, "session:inspect");
    }

    void requireClassroomAccountInspector(String authorization) {
        requireAuthScope(authorization, List.of("learning-service"), "classroom:account:inspect");
    }

    private void requireAuthScope(String authorization, List<String> subjects, String scope) {
        if (authorization == null || !authorization.startsWith("Bearer ")) throw AuthError.denied();
        try {
            var jwt = decoder.decode(authorization.substring(7));
            if (!subjects.contains(jwt.getSubject())
                    || !List.of("auth-service").equals(jwt.getAudience())
                    || !scope.equals(jwt.getClaimAsString("scope"))
                    || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(Instant.now())) throw AuthError.denied();
        } catch (JwtException | IllegalArgumentException ex) {
            throw AuthError.denied();
        }
    }
}
