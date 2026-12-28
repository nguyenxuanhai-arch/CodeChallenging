package com.codechallenge.auth.security;

import org.springframework.http.ResponseCookie;

public final class AuthCookies {
    private AuthCookies() {}

    public static String cookie(String name, String value, String policy) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(true)
                .sameSite(policy)
                .path("/api/v1/auth")
                .build()
                .toString();
    }
}
