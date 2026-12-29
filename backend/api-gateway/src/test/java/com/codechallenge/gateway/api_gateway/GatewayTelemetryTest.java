package com.codechallenge.gateway.api_gateway;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;

class GatewayTelemetryTest {
    @Test
    void neverAcceptClientTraceOrBaggage() {
        var request = MockServerHttpRequest.get("/api")
                .header("traceparent", "00-11111111111111111111111111111111-1111111111111111-01")
                .header("X-User-Id", "other")
                .header("X-Roles", "ADMIN")
                .header("baggage", "secret=value")
                .header("X-Request-ID", "spoofed")
                .build();
        var response = new MockServerHttpResponse();
        new GatewayTelemetry()
                .publicBoundary()
                .apply((req, res) -> {
                    String trace = req.getHeaders().getFirst("traceparent");
                    Assertions.assertTrue(trace.matches("00-[a-f0-9]{32}-[a-f0-9]{16}-01"));
                    Assertions.assertFalse(trace.contains("1111111111111111"));
                    Assertions.assertNull(req.getHeaders().getFirst("baggage"));
                    Assertions.assertNull(req.getHeaders().getFirst("X-User-Id"));
                    Assertions.assertNull(req.getHeaders().getFirst("X-Roles"));
                    return res.setComplete();
                })
                .handle(request, response)
                .block();
        Assertions.assertEquals(
                36, response.getHeaders().getFirst("X-Request-ID").length());
    }
}
