package com.codechallenge.auth.workload;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.codechallenge.auth.error.AuthError;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

class WorkloadTokensTests {
    @Test
    void delegatedClaimsExpiryAndKeyRotation() throws Exception {
        var tokens = new WorkloadTokens();
        var p = new com.codechallenge.auth.session.domain.Principal(
                UUID.randomUUID(), UUID.randomUUID(), false, java.util.List.of());
        var expiry = java.time.Instant.now().plusSeconds(30);
        var token = tokens.delegate(p, expiry);
        var jwt = tokens.delegation(token);
        org.junit.jupiter.api.Assertions.assertEquals(p.session().toString(), jwt.getClaimAsString("sid"));
        org.junit.jupiter.api.Assertions.assertTrue(!jwt.getExpiresAt().isAfter(expiry));
        assertThrows(AuthError.class, () -> new WorkloadTokens().delegation(token));
        assertThrows(AuthError.class, () -> tokens.delegation(tokens.grant("submission-service", "submission:config")));
        assertThrows(
                AuthError.class,
                () -> tokens.delegate(p, java.time.Instant.now().minusSeconds(1)));
        assertThrows(AuthError.class, () -> tokens.grant("submission-service", "submission:admission"));
        var shortToken = tokens.delegate(p, java.time.Instant.now().plusMillis(100));
        Thread.sleep(150);
        assertThrows(AuthError.class, () -> tokens.delegation(shortToken));
    }

    @Test
    void deniesInvalidRegistrationsAndCrossServiceGrants() throws Exception {
        var tokens = new WorkloadTokens();
        var user = UUID.randomUUID().toString();
        var gateway = UUID.randomUUID().toString();
        var worker = UUID.randomUUID().toString();
        for (String entry : java.util.List.of(
                "a:" + user,
                "a:short",
                "a:" + worker + ",b:" + worker,
                "a:" + worker + ",a:" + UUID.randomUUID(),
                "bad id:" + worker)) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new SessionIntrospection(tokens, null, user, gateway, "", entry, "", ""));
        }
        for (String client : java.util.List.of("api-gateway", "user-service")) {
            for (String scope : java.util.List.of("lease:inspect", "test-suite:verify", "test-suite:read")) {
                assertThrows(AuthError.class, () -> tokens.grant(client, scope));
            }
        }
        var wrongTarget = tokens.grant("problem-service", "lease:inspect");
        assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer " + wrongTarget));
    }

    @Test
    void revokingClientStopsIssuanceAndExpiryOrRotationStopsVerification() throws Exception {
        var tokens = new WorkloadTokens();
        var user = UUID.randomUUID().toString();
        var gateway = UUID.randomUUID().toString();
        var secret = UUID.randomUUID().toString();
        var active = new SessionIntrospection(tokens, null, user, gateway, "", "one:" + secret, "", "");
        var revoked = new SessionIntrospection(tokens, null, user, gateway, "", "", "", "");
        var request = new MockHttpServletRequest();
        request.addParameter("grant_type", "client_credentials");
        request.addParameter("scope", "test-suite:read");
        String auth = "Basic "
                + java.util.Base64.getEncoder()
                        .encodeToString(("judging-one:" + secret).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        request.addHeader("Authorization", auth);
        String issued = (String) active.token(auth, "client_credentials", "test-suite:read", request)
                .get("access_token");
        assertThrows(AuthError.class, () -> revoked.token(auth, "client_credentials", "test-suite:read", request));
        var decoder = decoder(tokens);
        for (String scope : java.util.List.of("attempt:claim", "attempt-source:read", "attempt-result:write")) {
            request.setParameter("scope", scope);
            var grant = decoder.decode((String)
                    active.token(auth, "client_credentials", scope, request).get("access_token"));
            org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("submission-service"), grant.getAudience());
            org.junit.jupiter.api.Assertions.assertEquals("judging-service", grant.getSubject());
            org.junit.jupiter.api.Assertions.assertEquals(scope, grant.getClaimAsString("scope"));
            org.junit.jupiter.api.Assertions.assertEquals("one", grant.getClaimAsString("workerId"));
            org.junit.jupiter.api.Assertions.assertEquals("judging-one", grant.getClaimAsString("client_id"));
            assertThrows(AuthError.class, () -> revoked.token(auth, "client_credentials", scope, request));
            assertThrows(AuthError.class, () -> tokens.grant("problem-service", scope));
        }
        assertThrows(AuthError.class, () -> tokens.grant("judging-one", "attempt:claim attempt-source:read"));
        var jwt = decoder.decode(issued);
        var expiration = new JwtTimestampValidator(Duration.ZERO);
        expiration.setClock(Clock.fixed(jwt.getExpiresAt().plusSeconds(1), ZoneOffset.UTC));
        decoder.setJwtValidator(expiration);
        assertThrows(JwtException.class, () -> decoder.decode(issued));
        var rotated = new WorkloadTokens();
        var current = decoder(rotated);
        assertThrows(JwtException.class, () -> current.decode(issued));
        assertDoesNotThrow(() -> current.decode(rotated.profileGrant()));
    }

    private NimbusJwtDecoder decoder(WorkloadTokens tokens) throws Exception {
        var key = com.nimbusds.jose.jwk.JWKSet.parse(tokens.publicKeys())
                .getKeys()
                .getFirst()
                .toRSAKey();
        return NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build();
    }

    @Test
    void submissionAndLearningHaveDistinctGrants() throws Exception {
        var tokens = new WorkloadTokens();
        var grants = java.util.Map.of("submission:config", "problem-service");
        for (var entry : grants.entrySet()) {
            var jwt = com.nimbusds.jwt.SignedJWT.parse(tokens.grant("submission-service", entry.getKey()));
            var claims = jwt.getJWTClaimsSet();
            org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(entry.getValue()), claims.getAudience());
            org.junit.jupiter.api.Assertions.assertEquals("submission-service", claims.getSubject());
            org.junit.jupiter.api.Assertions.assertEquals(entry.getKey(), claims.getStringClaim("scope"));
            assertThrows(AuthError.class, () -> tokens.grant("learning-service", entry.getKey()));
        }
        assertDoesNotThrow(
                () -> tokens.requireInspector("Bearer " + tokens.grant("submission-service", "session:inspect")));
        assertDoesNotThrow(() -> tokens.grant("learning-service", "grade-source:read"));
        String session = "Bearer " + tokens.grant("learning-service", "session:inspect");
        String account = "Bearer " + tokens.grant("learning-service", "classroom:account:inspect");
        assertDoesNotThrow(() -> tokens.requireInspector(session));
        assertDoesNotThrow(() -> tokens.requireClassroomAccountInspector(account));
        assertThrows(AuthError.class, () -> tokens.requireInspector(account));
        assertThrows(AuthError.class, () -> tokens.requireClassroomAccountInspector(session));
        assertThrows(AuthError.class, () -> tokens.grant("api-gateway", "classroom:account:inspect"));
        assertThrows(AuthError.class, () -> tokens.grant("submission-service", "test-suite:read"));
        assertThrows(AuthError.class, () -> tokens.grant("submission-service", "grade-source:read"));
    }

    @Test
    void separatesProvisionerFromInspectors() throws Exception {
        var tokens = new WorkloadTokens();
        for (var client : java.util.List.of("api-gateway", "user-service", "problem-service")) {
            var bearer = "Bearer " + tokens.grant(client, "session:inspect");
            assertDoesNotThrow(() -> tokens.requireInspector(bearer));
        }
        assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer " + tokens.profileGrant()));
        assertThrows(AuthError.class, () -> tokens.grant("other", "session:inspect"));
        assertThrows(AuthError.class, () -> tokens.requireInspector(null));
        assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer opaque"));
        assertFalse(com.nimbusds.jose.jwk.JWKSet.parse(tokens.publicKeys())
                .getKeys()
                .getFirst()
                .isPrivate());
    }
}
