package com.codechallenge.auth.workload;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.codechallenge.auth.error.AuthError;
import org.junit.jupiter.api.Test;

class WorkloadTokensTests {
    @Test
    void separatesProvisionerFromInspectors() throws Exception {
        var tokens = new WorkloadTokens();
        for (var client : java.util.List.of("api-gateway", "user-service", "problem-service")) {
            var bearer = "Bearer " + tokens.introspectionGrant(client);
            assertDoesNotThrow(() -> tokens.requireInspector(bearer));
        }
        assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer " + tokens.profileGrant()));
        assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer " + tokens.introspectionGrant("other")));
        assertThrows(AuthError.class, () -> tokens.requireInspector(null));
        assertThrows(AuthError.class, () -> tokens.requireInspector("Bearer opaque"));
        assertFalse(com.nimbusds.jose.jwk.JWKSet.parse(tokens.publicKeys())
                .getKeys()
                .getFirst()
                .isPrivate());
    }
}
