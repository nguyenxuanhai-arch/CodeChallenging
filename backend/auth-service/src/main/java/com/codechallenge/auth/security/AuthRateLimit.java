package com.codechallenge.auth.security;

import com.codechallenge.auth.error.AuthError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class AuthRateLimit implements WebMvcConfigurer, HandlerInterceptor {
    private static final int MAX_KEYS = 50000;
    private static final long WINDOW = TimeUnit.MINUTES.toNanos(1);
    private final Map<Key, Integer> counts = new HashMap<>();
    private final int limit;
    private final String gateway;
    private final LongSupplier clock;
    private long start;

    private record Key(String peer, String operation) {}

    @Autowired
    AuthRateLimit(@Value("${auth.requests-per-minute:30}") int limit, @Value("${auth.gateway-ip:}") String gateway) {
        this(limit, gateway, System::nanoTime);
    }

    AuthRateLimit(int limit, String gateway, LongSupplier clock) {
        if (limit < 1) throw new IllegalArgumentException("Invalid Auth request limit");
        this.limit = limit;
        this.gateway = gateway;
        this.clock = clock;
        this.start = clock.getAsLong();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/v1/auth/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod)) return true;
        String path = (String) request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (!"POST".equals(request.getMethod()) && !path.startsWith("/api/v1/auth/oauth/")) return true;
        String peer = request.getRemoteAddr();
        String client = request.getHeader("X-Auth-Client-IP");
        if (!gateway.isBlank() && gateway.equals(peer) && client != null && !client.isBlank()) peer = client;
        long retry = acquire(new Key(peer, path));
        if (retry > 0) {
            response.setHeader("Retry-After", Long.toString(retry));
            throw new AuthError(429, "RATE_LIMITED");
        }
        return true;
    }

    private synchronized long acquire(Key key) {
        long now = clock.getAsLong();
        if (now - start >= WINDOW) {
            counts.clear();
            start = now;
        }
        int used = counts.getOrDefault(key, 0);
        if (used >= limit || (used == 0 && counts.size() >= MAX_KEYS)) {
            return 1 + TimeUnit.NANOSECONDS.toSeconds(WINDOW - (now - start) - 1);
        }
        counts.put(key, used + 1);
        return 0;
    }
}
