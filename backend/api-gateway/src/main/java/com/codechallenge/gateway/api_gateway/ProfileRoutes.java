package com.codechallenge.gateway.api_gateway;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.reactive.ReactorLoadBalancerExchangeFilterFunction;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Configuration
class ProfileRoutes {
    private record Grant(@JsonProperty("access_token") String token) {}

    private record Inspection(Boolean active) {}

    @Bean
    RouteLocator ownProfile(
            RouteLocatorBuilder builder,
            WebClient.Builder clients,
            SslBundles bundles,
            ReactorLoadBalancerExchangeFilterFunction discovery,
            @Value("${identity.gateway-secret}") String secret) {
        var http = HttpClient.newBuilder()
                .sslContext(bundles.getBundle("peer").createSslContext())
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        var auth = clients.baseUrl("https://auth-service/internal/v1")
                .filter(discovery)
                .clientConnector(new JdkClientHttpConnector(http))
                .build();
        org.springframework.cloud.gateway.filter.GatewayFilter session = (exchange, chain) -> {
            var headers = exchange.getRequest().getHeaders();
            var value = headers.getFirst("Authorization");
            if (value == null
                    || !value.startsWith("Bearer ")
                    || headers.get("Authorization").size() != 1) return reject(exchange, HttpStatus.UNAUTHORIZED);
            return inspect(auth, secret, value.substring(7), headers.getFirst("X-Request-ID"))
                    .timeout(Duration.ofSeconds(5))
                    .map(active -> active ? HttpStatus.OK : HttpStatus.UNAUTHORIZED)
                    .defaultIfEmpty(HttpStatus.SERVICE_UNAVAILABLE)
                    .onErrorReturn(HttpStatus.SERVICE_UNAVAILABLE)
                    .flatMap(status -> status == HttpStatus.OK ? chain.filter(exchange) : reject(exchange, status));
        };
        return builder.routes()
                .route("own-profile", r -> r.path("/api/v1/me/profile")
                        .and()
                        .method(HttpMethod.GET)
                        .filters(f -> f.filter(session))
                        .uri("lb:https://user-service"))
                .route("submissions-v1", r -> r.path(
                                "/api/v1/submissions",
                                "/api/v1/submissions/**",
                                "/api/v1/admin/rejudge-batches",
                                "/api/v1/admin/rejudge-batches/**")
                        .and()
                        .method(HttpMethod.GET, HttpMethod.POST)
                        .filters(f -> f.filter(session))
                        .uri("lb:https://submission-service"))
                .route("classroom-v1", r -> r.path(
                                "/api/v1/classes",
                                "/api/v1/classes/*",
                                "/api/v1/classes/*/archivals",
                                "/api/v1/classes/*/invitations",
                                "/api/v1/classes/*/invitations/*",
                                "/api/v1/classes/*/groups",
                                "/api/v1/classes/*/memberships",
                                "/api/v1/classes/*/memberships/*",
                                "/api/v1/classes/*/me/membership",
                                "/api/v1/classes/*/teaching-assistant-assignments",
                                "/api/v1/class-memberships")
                        .and()
                        .method(HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE)
                        .filters(f -> f.filter(session)
                                .removeRequestHeader("X-User-Id")
                                .removeRequestHeader("X-User-Roles")
                                .removeRequestHeader("X-Roles")
                                .removeRequestHeader("X-Role"))
                        .uri("lb:https://learning-service"))
                .build();
    }

    private Mono<Boolean> inspect(WebClient auth, String secret, String token, String requestId) {
        return auth.post()
                .uri("/token")
                .header("X-Request-ID", requestId)
                .headers(h -> h.setBasicAuth("api-gateway", secret))
                .body(BodyInserters.fromFormData("grant_type", "client_credentials")
                        .with("scope", "session:inspect"))
                .retrieve()
                .bodyToMono(Grant.class)
                .flatMap(grant -> auth.post()
                        .uri("/introspect")
                        .header("X-Request-ID", requestId)
                        .headers(h -> h.setBearerAuth(grant.token()))
                        .body(BodyInserters.fromFormData("token", token))
                        .retrieve()
                        .bodyToMono(Inspection.class))
                .map(Inspection::active);
    }

    private Mono<Void> reject(ServerWebExchange exchange, HttpStatus status) {
        exchange.getResponse().setStatusCode(status);
        return exchange.getResponse().setComplete();
    }
}
