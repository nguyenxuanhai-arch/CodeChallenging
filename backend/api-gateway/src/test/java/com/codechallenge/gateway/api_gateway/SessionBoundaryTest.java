package com.codechallenge.gateway.api_gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class SessionBoundaryTest {
    private static final String ADMIN = "/api/v1/admin/problems";
    private static final String ACTIVE = "{\"active\":true,\"sub\":\"00000000-0000-4000-8000-000000000001\",\"roles\":";
    private final AtomicInteger inspections = new AtomicInteger();
    private String result;

    private final GlobalFilter filter = new ProfileRoutes()
            .protect(
                    WebClient.builder()
                            .exchangeFunction(request -> {
                                String body = "{\"access_token\":\"workload\"}";
                                if (request.url().getPath().endsWith("/introspect")) {
                                    inspections.incrementAndGet();
                                    if (result == null) return Mono.error(new IllegalStateException());
                                    body = result;
                                }
                                return Mono.just(ClientResponse.create(HttpStatus.OK)
                                        .header("Content-Type", "application/json")
                                        .body(body)
                                        .build());
                            })
                            .build(),
                    "fixture");

    private void check(String path, HttpStatus expected, String... authorization) {
        var request = MockServerHttpRequest.get(path)
                .header("X-Request-ID", "fixture")
                .header("X-Role", "ADMIN");
        for (String value : authorization) request.header("Authorization", value);
        var exchange = MockServerWebExchange.from(request.build());
        filter.filter(exchange, downstream -> {
                    downstream.getResponse().setStatusCode(HttpStatus.NO_CONTENT);
                    return downstream.getResponse().setComplete();
                })
                .block();
        assertEquals(expected, exchange.getResponse().getStatusCode());
        if (expected.isError()) {
            assertEquals(
                    org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON,
                    exchange.getResponse().getHeaders().getContentType());
            org.junit.jupiter.api.Assertions.assertTrue(
                    exchange.getResponse().getBodyAsString().block().contains("\"status\":" + expected.value()));
        }
    }

    @Test
    void submissionsRequireSessionAndRejudgeRequiresAdmin() {
        check("/api/v1/submissions", HttpStatus.UNAUTHORIZED);
        check("/api/v1/submissions/1", HttpStatus.UNAUTHORIZED);
        result = ACTIVE + "[]}";
        check("/api/v1/submissions", HttpStatus.NO_CONTENT, "Bearer a");
        check("/api/v1/submissions/1", HttpStatus.NO_CONTENT, "Bearer a");
        check("/api/v1/admin/rejudge-batches", HttpStatus.FORBIDDEN, "Bearer a");
        result = ACTIVE + "[\"ADMIN\"]}";
        check("/api/v1/admin/rejudge-batches/1", HttpStatus.NO_CONTENT, "Bearer a");
        assertEquals(4, inspections.get());
    }

    @Test
    void noImplicitIdentity() {
        check(ADMIN, HttpStatus.UNAUTHORIZED);
        check(ADMIN, HttpStatus.UNAUTHORIZED, "Bearer a", "Bearer b");
        check("/api/v1/problems", HttpStatus.NO_CONTENT);
        assertEquals(0, inspections.get());
    }

    @Test
    void checksAgainOnEveryRequest() {
        result = ACTIVE + "[\"ADMIN\"]}";
        check(ADMIN, HttpStatus.NO_CONTENT, "Bearer a");
        result = "{\"active\":false}";
        check(ADMIN, HttpStatus.UNAUTHORIZED, "Bearer a");
        result = ACTIVE + "[\"CONTENT_EDITOR\"]}";
        check("/api/v1/admin/test-suites/1", HttpStatus.FORBIDDEN, "Bearer a");
        check("/api/v1/me/profile", HttpStatus.NO_CONTENT, "Bearer a");
        assertEquals(4, inspections.get());
    }

    @Test
    void unavailableOrIncompleteInspectionDoesNotAuthorize() {
        check(ADMIN, HttpStatus.SERVICE_UNAVAILABLE, "Bearer a");
        result = "{\"active\":true,\"roles\":[\"ADMIN\"]}";
        check(ADMIN, HttpStatus.SERVICE_UNAVAILABLE, "Bearer a");
    }
}
