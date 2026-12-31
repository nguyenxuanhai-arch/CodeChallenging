package com.codechallenge.gateway.api_gateway;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

@Configuration
class ProblemRoutes {
    @Bean
    RouteLocator problems(RouteLocatorBuilder builder) {
        return builder.routes()
                .route("problem-v1", r -> r.path("/api/v1/problems", "/api/v1/problems/{id}/versions/{version}")
                        .and()
                        .method(HttpMethod.GET)
                        .uri("lb:https://problem-service"))
                .route("problem-admin-v1", r -> r.path(
                                "/api/v1/admin/problems", "/api/v1/admin/problems/**", "/api/v1/admin/test-suites/**")
                        .and()
                        .method(HttpMethod.GET, HttpMethod.POST, HttpMethod.PATCH, HttpMethod.DELETE)
                        .filters(filters -> filters.setRequestSize(40L * 1048576))
                        .uri("lb:https://problem-service"))
                .build();
    }
}
