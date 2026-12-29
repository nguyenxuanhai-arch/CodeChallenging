package com.codechallenge.gateway.api_gateway;

import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.reactive.HttpHandlerDecoratorFactory;

@Configuration
class GatewayTelemetry {
    // Run before WebFlux extracts an untrusted trace context from the public request.
    @Bean
    HttpHandlerDecoratorFactory publicBoundary() {
        return handler -> (request, response) -> {
            long start = System.nanoTime();
            String requestId = UUID.randomUUID().toString();
            String trace = UUID.randomUUID().toString().replace("-", "");
            String parent = "00-" + trace + "-"
                    + UUID.randomUUID().toString().replace("-", "").substring(0, 16) + "-01";
            var clean = request.mutate()
                    .headers(h -> {
                        h.remove("X-User-Id");
                        h.remove("X-Role");
                        h.remove("X-Roles");
                        h.remove("X-User-Roles");
                        h.remove("X-Authenticated-User");
                        h.remove("baggage");
                        h.remove("tracestate");
                        h.set("traceparent", parent);
                        h.set("X-Request-ID", requestId);
                    })
                    .build();
            response.beforeCommit(() -> {
                response.getHeaders().set("X-Request-ID", requestId);
                return reactor.core.publisher.Mono.empty();
            });
            return handler.handle(clean, response).doFinally(signal -> {
                var status = response.getStatusCode();
                var event = LoggerFactory.getLogger(GatewayTelemetry.class).atInfo();
                if (org.slf4j.MDC.get("traceId") == null) event.addKeyValue("traceId", trace);
                event.addKeyValue("operation", "gateway.request")
                        .addKeyValue("requestId", requestId)
                        .addKeyValue("duration", (System.nanoTime() - start) / 1_000_000)
                        .addKeyValue("outcome", status == null ? signal.name() : Integer.toString(status.value()))
                        .log("HTTP");
            });
        };
    }
}
