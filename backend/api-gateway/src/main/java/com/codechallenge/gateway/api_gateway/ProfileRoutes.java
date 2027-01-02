package com.codechallenge.gateway.api_gateway;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.reactive.ReactorLoadBalancerExchangeFilterFunction;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.http.codec.json.Jackson2JsonEncoder;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

@Configuration
class ProfileRoutes {
    private final Jackson2JsonEncoder errors = new Jackson2JsonEncoder();

    interface SessionFilter extends GlobalFilter, Ordered {
        @Override
        default int getOrder() {
            return -10;
        }
    }

    private record Grant(@JsonProperty("access_token") String token) {}

    private record Inspection(Boolean active, UUID sub, List<String> roles) {}

    @Bean
    RouteLocator ownProfile(RouteLocatorBuilder builder) {
        return builder.routes()
                .route("own-profile", r -> r.path("/api/v1/me/profile")
                        .and()
                        .method(HttpMethod.GET)
                        .uri("lb:https://user-service"))
                .route("submissions-v1", r -> r.path(
                                "/api/v1/submissions",
                                "/api/v1/submissions/**",
                                "/api/v1/admin/rejudge-batches",
                                "/api/v1/admin/rejudge-batches/**")
                        .and()
                        .method(HttpMethod.GET, HttpMethod.POST)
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
                                "/api/v1/classes/*/labs",
                                "/api/v1/classes/*/labs/*",
                                "/api/v1/classes/*/labs/*/deadline-versions",
                                "/api/v1/classes/*/lab-drafts",
                                "/api/v1/classes/*/lab-drafts/*",
                                "/api/v1/classes/*/lab-drafts/*/publications",
                                "/api/v1/classes/*/lab-problem-versions/*",
                                "/api/v1/classes/*/lab-access-restorations",
                                "/api/v1/class-memberships")
                        .and()
                        .method(HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE)
                        .uri("lb:https://learning-service"))
                .build();
    }

    @Bean
    SessionFilter sessionBoundary(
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
        return protect(auth, secret);
    }

    SessionFilter protect(WebClient auth, String secret) {
        var admin = PathPatternParser.defaultInstance.parse("/api/v1/admin/**");
        var profile = PathPatternParser.defaultInstance.parse("/api/v1/me/profile");
        var submissions = PathPatternParser.defaultInstance.parse("/api/v1/submissions/**");
        var classes = PathPatternParser.defaultInstance.parse("/api/v1/classes/**");
        var memberships = PathPatternParser.defaultInstance.parse("/api/v1/class-memberships");
        return (exchange, chain) -> {
            var path = exchange.getRequest().getPath().pathWithinApplication();
            boolean management = admin.matches(path);
            if (!management
                    && !profile.matches(path)
                    && !submissions.matches(path)
                    && !classes.matches(path)
                    && !memberships.matches(path)) return chain.filter(exchange);
            var headers = exchange.getRequest().getHeaders();
            var value = headers.getFirst("Authorization");
            if (value == null
                    || !value.startsWith("Bearer ")
                    || value.length() == 7
                    || value.contains(",")
                    || headers.get("Authorization").size() != 1) return reject(exchange, HttpStatus.UNAUTHORIZED);
            return inspect(auth, secret, value.substring(7), headers.getFirst("X-Request-ID"))
                    .timeout(Duration.ofSeconds(5))
                    .map(result -> authorize(result, management))
                    .defaultIfEmpty(HttpStatus.SERVICE_UNAVAILABLE)
                    .onErrorReturn(HttpStatus.SERVICE_UNAVAILABLE)
                    .flatMap(status -> status == HttpStatus.OK ? chain.filter(exchange) : reject(exchange, status));
        };
    }

    private HttpStatus authorize(Inspection result, boolean management) {
        if (Boolean.FALSE.equals(result.active())) return HttpStatus.UNAUTHORIZED;
        if (result.active() == null || result.sub() == null || result.roles() == null)
            return HttpStatus.SERVICE_UNAVAILABLE;
        if (management && !result.roles().contains("ADMIN")) return HttpStatus.FORBIDDEN;
        return HttpStatus.OK;
    }

    private Mono<Inspection> inspect(WebClient auth, String secret, String token, String requestId) {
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
                        .bodyToMono(Inspection.class));
    }

    private Mono<Void> reject(ServerWebExchange exchange, HttpStatus status) {
        exchange.getResponse().setStatusCode(status);
        var response = exchange.getResponse();
        var code =
                switch (status) {
                    case UNAUTHORIZED -> "AUTH_REQUIRED";
                    case FORBIDDEN -> "FORBIDDEN";
                    default -> "DEPENDENCY_UNAVAILABLE";
                };
        var trace = exchange.getRequest().getHeaders().getFirst("traceparent");
        String traceId =
                trace == null || trace.length() < 35 ? UUID.randomUUID().toString() : trace.substring(3, 35);
        var problem = Map.of(
                "type",
                "about:blank",
                "title",
                status.getReasonPhrase(),
                "status",
                status.value(),
                "code",
                code,
                "traceId",
                traceId);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        return response.writeWith(Mono.just(errors.encodeValue(
                problem,
                response.bufferFactory(),
                ResolvableType.forInstance(problem),
                MediaType.APPLICATION_PROBLEM_JSON,
                Map.of())));
    }
}
