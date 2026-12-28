package com.codechallenge.auth.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.codechallenge.auth.error.AuthError;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

class AuthRateLimitTests {
    @Test
    void isolatesClientsAndOperationsAndRestoresBudget() throws Exception {
        var time = new AtomicLong();
        var limiter = new AuthRateLimit(1, "127.0.0.1", time::get);
        var handler =
                new HandlerMethod(this, getClass().getDeclaredMethod("isolatesClientsAndOperationsAndRestoresBudget"));
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        request.setRemoteAddr("127.0.0.1");
        request.setMethod("GET");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/auth/oauth/{provider}/authorize");
        request.addHeader("X-Auth-Client-IP", "192.0.2.1");
        assertTrue(limiter.preHandle(request, response, handler));
        time.set(TimeUnit.MILLISECONDS.toNanos(59999));
        assertEquals(429, assertThrows(AuthError.class, () -> limiter.preHandle(request, response, handler)).status);
        assertEquals("1", response.getHeader("Retry-After"));
        request.removeHeader("X-Auth-Client-IP");
        request.addHeader("X-Auth-Client-IP", "192.0.2.2");
        assertTrue(limiter.preHandle(request, response, handler));
        request.setMethod("POST");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/auth/sessions");
        assertTrue(limiter.preHandle(request, response, handler));
        time.set(TimeUnit.MINUTES.toNanos(1));
        assertTrue(limiter.preHandle(request, response, handler));
        request.setMethod("GET");
        assertTrue(limiter.preHandle(request, response, handler));
    }
}
