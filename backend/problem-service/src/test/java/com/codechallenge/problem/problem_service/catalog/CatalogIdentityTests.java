package com.codechallenge.problem.problem_service.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.UUID;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class CatalogIdentityTests {
    private final UUID user = UUID.randomUUID();

    private CatalogIdentity identity(String extra) throws Exception {
        var builder = RestClient.builder().baseUrl("https://auth-service/internal/v1");
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://auth-service/internal/v1/token"))
                .andRespond(withSuccess("{\"access_token\":\"fixture\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://auth-service/internal/v1/introspect"))
                .andRespond(withSuccess(
                        "{\"active\":true,\"sub\":\"" + user + "\",\"roles\":[\"ADMIN\",\"CONTENT_EDITOR\"]" + extra
                                + "}",
                        MediaType.APPLICATION_JSON));
        var bundles = mock(SslBundles.class);
        var bundle = mock(SslBundle.class);
        when(bundles.getBundle("peer")).thenReturn(bundle);
        when(bundle.createSslContext()).thenReturn(SSLContext.getDefault());
        var identity = new CatalogIdentity(
                RestClient.builder(),
                bundles,
                mock(LoadBalancerClient.class),
                "fixture-workload-secret-at-least-32-characters",
                "different-cursor");
        ReflectionTestUtils.setField(identity, "auth", builder.build());
        return identity;
    }

    private HttpHeaders headers() {
        var h = new HttpHeaders();
        h.setBearerAuth("fixture-user-or-delegation");
        return h;
    }

    @Test
    void ordinarySessionRetainsSubjectAndAdminRoles() throws Exception {
        var result = identity("").inspect(headers());
        assertEquals(user, result.sub());
        assertTrue(result.roles().containsAll(java.util.List.of("ADMIN", "CONTENT_EDITOR")));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                ",\"act\":{\"sub\":\"learning-service\"}",
                ",\"scope\":\"lab:metadata:read\"",
                ",\"aud\":[\"problem-service\"]",
                ",\"act\":null",
                ",\"scope\":null",
                ",\"aud\":null"
            })
    void delegationCannotBecomeOrdinarySessionEvenWithAdminRoles(String extra) throws Exception {
        var client = identity(extra);
        assertEquals(401, assertThrows(CatalogError.class, () -> client.inspect(headers())).status);
    }
}
