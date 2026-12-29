package com.codechallenge.auth.workload;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.codechallenge.auth.error.AuthError;
import org.junit.jupiter.api.Test;

class WorkloadTokensTests {
    @Test
    void learningCanOnlyReadGradeSources() throws Exception {
        var tokens = new WorkloadTokens();
        String user = java.util.UUID.randomUUID().toString();
        String gateway = java.util.UUID.randomUUID().toString();
        String secret = java.util.UUID.randomUUID().toString();
        var controller = new SessionIntrospection(tokens, null, user, gateway, "", "", secret);
        String auth = "Basic "
                + java.util.Base64.getEncoder()
                        .encodeToString(
                                ("learning-service:" + secret).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThrows(AuthError.class, () -> controller.token(auth, "client_credentials", "session:inspect"));
        assertThrows(AuthError.class, () -> controller.token(auth, "client_credentials", "submission:config"));
        var grant = (String) controller
                .token(auth, "client_credentials", "grade-source:read")
                .get("access_token");
        assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer " + grant));
        var claims = com.nimbusds.jwt.SignedJWT.parse(grant).getJWTClaimsSet();
        org.junit.jupiter.api.Assertions.assertEquals("learning-service", claims.getSubject());
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("submission-service"), claims.getAudience());
        org.junit.jupiter.api.Assertions.assertEquals("grade-source:read", claims.getStringClaim("scope"));
    }

    @Test
    void separatesProvisionerFromInspectors() throws Exception {
        var tokens = new WorkloadTokens();
        for (var client : java.util.List.of("api-gateway", "user-service", "problem-service", "submission-service")) {
            var bearer = "Bearer " + tokens.introspectionGrant(client);
            assertDoesNotThrow(() -> tokens.requireInspector(bearer));
        }
        assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer " + tokens.profileGrant()));
        assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer " + tokens.introspectionGrant("other")));
        for (var scope : java.util.List.of("submission:config", "submission:admission")) {
            assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer " + tokens.submissionGrant(scope)));
        }
        assertThrows(AuthError.class, () -> tokens.requireInspector(null));
        assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer opaque"));
        assertFalse(com.nimbusds.jose.jwk.JWKSet.parse(tokens.publicKeys())
                .getKeys()
                .getFirst()
                .isPrivate());
    }
}
