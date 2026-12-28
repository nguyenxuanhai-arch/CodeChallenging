package com.codechallenge.auth.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class AuthSecurity {
    @Bean
    SecurityFilterChain authV1(HttpSecurity http) throws Exception {
        // Bearer credentials are checked in the service. Refresh requires an exact Origin.
        return http.cors(c -> c.disable())
                .csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(
                        a -> a.requestMatchers(org.springframework.http.HttpMethod.GET, "/actuator/health")
                                .permitAll()
                                .requestMatchers("/api/v1/auth/**")
                                .permitAll()
                                .anyRequest()
                                .denyAll())
                .build();
    }
}
