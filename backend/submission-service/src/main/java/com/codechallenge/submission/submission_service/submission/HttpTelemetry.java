package com.codechallenge.submission.submission_service.submission;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE + 10)
class HttpTelemetry extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        String incoming = req.getHeader("X-Request-ID");
        String id = incoming != null && incoming.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
                ? incoming
                : UUID.randomUUID().toString();
        try (var request = MDC.putCloseable("requestId", id)) {
            res.setHeader("X-Request-ID", id);
            res.setHeader("Cache-Control", "no-store");
            try {
                chain.doFilter(req, res);
            } finally {
                LoggerFactory.getLogger(HttpTelemetry.class)
                        .atInfo()
                        .addKeyValue("operation", "http.server")
                        .addKeyValue("duration", (System.nanoTime() - start) / 1_000_000)
                        .addKeyValue("outcome", Integer.toString(res.getStatus()))
                        .log("HTTP");
            }
        }
    }
}
