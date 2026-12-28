package com.codechallenge.gateway.api_gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

class AuthRoutesTests {
    @Test
    void forwardsAuthOnlyAndReplacesClientHeader() throws Exception {
        var upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            try (exchange) {
                var echo = exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                        + exchange.getRequestHeaders().getFirst("X-Auth-Client-IP");
                var bytes = echo.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        upstream.start();
        try (var app = new SpringApplicationBuilder(ApiGatewayApplication.class)
                        .run(
                                "--server.port=0",
                                "--server.address=127.0.0.1",
                                "--eureka.client.enabled=false",
                                "--gateway.auth-uri=http://127.0.0.1:"
                                        + upstream.getAddress().getPort());
                var client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
            for (String path : new String[] {
                "/api/v1/auth/sessions",
                "/api/v1/auth/sessions/refresh",
                "/api/v1/auth/oauth/github/callback?error=denied",
                "/internal/v1/introspect",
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
            upstream.stop(0);
        }
    }
}
