package com.codechallenge.problem.problem_service.catalog;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class CatalogSecurity {
    @Bean
    SecurityFilterChain catalog(HttpSecurity http) throws Exception {
        return http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(c -> c.ignoringRequestMatchers(
                        "/api/v1/admin/problems",
                        "/api/v1/admin/problems/**",
                        "/api/v1/admin/test-suites/**",
                        "/internal/v1/problem/submission-configs/resolve"))
                .authorizeHttpRequests(a -> a.requestMatchers("/actuator/health", "/actuator/prometheus")
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/problems", "/api/v1/problems/*/versions/*")
                        .access((auth, ctx) -> new org.springframework.security.authorization.AuthorizationDecision(
                                ctx.getRequest().isSecure()))
                        .requestMatchers(
                                "/api/v1/admin/problems",
                                "/api/v1/admin/problems/**",
                                "/api/v1/admin/test-suites/**",
                                "/internal/v1/problem/submission-configs/resolve",
                                "/internal/v1/problem/problem-versions/*/lab-metadata",
                                "/internal/v1/problem/test-suites/*/attempts/*")
                        .access((auth, ctx) -> new org.springframework.security.authorization.AuthorizationDecision(
                                ctx.getRequest().isSecure()))
                        .anyRequest()
                        .denyAll())
                .build();
    }
}
