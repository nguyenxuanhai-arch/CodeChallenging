package com.codechallenge.gateway.api_gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class AuthRoutes {
    private static final String ROOT = "/api/v1/auth/";

    @Bean
    RouteLocator authApi(
            RouteLocatorBuilder builder, @Value("${gateway.auth-uri:lb:https://auth-service}") String uri) {
        return builder.routes()
                .route("auth-v1", route -> route.path(
                                ROOT + "registrations",
                                ROOT + "email-verifications",
                                ROOT + "password-resets",
                                ROOT + "password-reset-confirmations",
                                ROOT + "password-changes",
                                ROOT + "sessions",
                                ROOT + "sessions/{id}",
                                ROOT + "methods",
                                ROOT + "methods/{id}",
                                ROOT + "oauth/{provider}/authorize",
                                ROOT + "oauth/{provider}/callback",
                                ROOT + "oauth/{provider}/link-requests")
                        .filters(filters -> filters.filter((exchange, chain) -> {
                            var request = exchange.getRequest();
                            var peer = request.getRemoteAddress();
                            var forwarded = request.mutate()
                                    .headers(headers -> {
                                        headers.remove("X-Auth-Client-IP");
                                        if (peer != null)
                                            headers.set(
                                                    "X-Auth-Client-IP",
                                                    peer.getAddress().getHostAddress());
                                    })
                                    .build();
                            return chain.filter(
                                    exchange.mutate().request(forwarded).build());
                        }))
                        .uri(uri))
                .build();
    }
}
