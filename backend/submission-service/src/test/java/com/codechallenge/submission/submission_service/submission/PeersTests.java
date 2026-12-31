package com.codechallenge.submission.submission_service.submission;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.RestClient;

class PeersTests {
    @Test
    void retryKeepsGradeOperationIdentityAndPayload() throws Exception {
        var operation = UUID.randomUUID();
        var ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        var mapper = new ObjectMapper();
        var calls = new AtomicInteger();
        var builder = RestClient.builder().requestInterceptor((request, bytes, chain) -> {
            if (request.getURI().getHost().equals("auth-service")) {
                return json(mapper.writeValueAsBytes(Map.of("access_token", "fixture")));
            }
            assertEquals(HttpMethod.PUT, request.getMethod());
            assertEquals(
                    "https://learning-service/internal/v1/learning/labs/lab1/grade-operations/" + operation,
                    request.getURI().toString());
            assertEquals("Bearer fixture", request.getHeaders().getFirst("Authorization"));
            assertEquals(
                    mapper.valueToTree(Map.of("inputFingerprint", "fp", "affectedReceiptIds", ids)),
                    mapper.readTree(bytes));
            int attempt = calls.incrementAndGet();
            if (attempt == 1) throw new IOException("lost response");
            return json(mapper.writeValueAsBytes(Map.of(
                    "operationId",
                    operation,
                    "labId",
                    attempt == 4 ? "other" : "lab1",
                    "registeredAt",
                    "2026-12-25T12:00:00Z",
                    "state",
                    attempt == 2 ? "PENDING" : "RESOLVED")));
        });
        var bundles = mock(SslBundles.class);
        var bundle = mock(SslBundle.class);
        when(bundles.getBundle("peer")).thenReturn(bundle);
        when(bundle.createSslContext()).thenReturn(SSLContext.getDefault());
        var peers = new Peers(
                null,
                new RuntimeProfiles(),
                builder,
                bundles,
                mock(LoadBalancerClient.class),
                UUID.randomUUID().toString());
        assertEquals(
                503, assertThrows(Submission.Failure.class, () -> peers.pending("lab1", operation, ids, "fp")).status);
        peers.pending("lab1", operation, ids, "fp");
        peers.requireResolved("lab1", operation, ids, "fp");
        assertEquals(
                503,
                assertThrows(Submission.Failure.class, () -> peers.requireResolved("lab1", operation, ids, "fp"))
                        .status);
        assertEquals(4, calls.get());
    }

    private static MockClientHttpResponse json(byte[] bytes) {
        var response = new MockClientHttpResponse(bytes, HttpStatus.OK);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        return response;
    }
}
