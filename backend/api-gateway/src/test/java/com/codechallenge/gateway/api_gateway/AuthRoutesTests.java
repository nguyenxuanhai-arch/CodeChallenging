package com.codechallenge.gateway.api_gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServer;

class AuthRoutesTests {
    @Test
    void forwardsAuthOnlyAndReplacesClientHeader() throws Exception {
        var upstream = HttpServer.create()
                .host("127.0.0.1")
                .port(0)
                .handle((request, response) ->
                        response.sendString(Mono.just(request.method().name() + " " + request.uri() + " "
                                + request.requestHeaders().get("X-Auth-Client-IP"))))
                .bindNow();
        try (var app = new SpringApplicationBuilder(ApiGatewayApplication.class)
                        .run(
                                "--server.port=0",
                                "--server.address=127.0.0.1",
                                "--eureka.client.enabled=false",
                                "--gateway.auth-uri=http://127.0.0.1:" + upstream.port());
                var client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
            var routes = app.getBean("problems", org.springframework.cloud.gateway.route.RouteLocator.class);
            var route = routes.getRoutes().blockFirst(java.time.Duration.ofSeconds(5));
            assertEquals("problem-v1", route.getId());
            var admin = routes.getRoutes()
                    .filter(r -> r.getId().equals("problem-admin-v1"))
                    .blockFirst();
            var oversized = org.springframework.mock.web.server.MockServerWebExchange.from(
                    org.springframework.mock.http.server.reactive.MockServerHttpRequest.post(
                                    "/api/v1/admin/problems/p/versions/v/test-suites")
                            .header("Content-Length", "41943041"));
            admin.getFilters()
                    .getFirst()
                    .filter(oversized, ignored -> Mono.error(new AssertionError("Forwarded oversized request")))
                    .block();
            assertEquals(
                    org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE,
                    oversized.getResponse().getStatusCode());
            for (String path : java.util.List.of(
                    "/api/v1/admin/problems",
                    "/api/v1/admin/test-suites/s",
                    "/internal/v1/problem/test-suites/s/attempts/a",
                    "/api/v1/admin/users")) {
                var exchange = org.springframework.mock.web.server.MockServerWebExchange.from(
                        org.springframework.mock.http.server.reactive.MockServerHttpRequest.get(path));
                assertEquals(
                        path.startsWith("/api/v1/admin/p") || path.startsWith("/api/v1/admin/t"),
                        Mono.from(admin.getPredicate().apply(exchange)).block());
            }
            for (String path : new String[] {"/api/v1/problems", "/api/v1/problems/p/versions/v"}) {
                var exchange = org.springframework.mock.web.server.MockServerWebExchange.from(
                        org.springframework.mock.http.server.reactive.MockServerHttpRequest.get(path));
                assertEquals(
                        true,
                        reactor.core.publisher.Mono.from(route.getPredicate().apply(exchange))
                                .block());
            }
            for (String path : new String[] {
                "/api/v1/auth/sessions",
                "/api/v1/auth/sessions/refresh",
                "/api/v1/auth/oauth/github/callback?error=denied",
                "/internal/v1/introspect",
                "/api/v1/problems",
                "/api/v1/problems/one/versions/two",
                "/api/v1/auth/internal",
                "/api/auth/login"
            }) {
                String method = path.contains("callback") ? "GET" : "POST";
                var request = HttpRequest.newBuilder(URI.create(base + path))
                        .header("X-Auth-Client-IP", "192.0.2.1")
                        .method(method, HttpRequest.BodyPublishers.noBody())
                        .build();
                var result = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (path.contains("/sessions") || path.contains("/callback")) {
                    assertEquals(200, result.statusCode());
                    assertEquals(method + " " + path + " 127.0.0.1", result.body());
                } else {
                    assertEquals(404, result.statusCode());
                }
            }
        } finally {
            upstream.disposeNow();
        }
    }
}
