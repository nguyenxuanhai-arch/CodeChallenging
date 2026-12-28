package com.codechallenge.auth.error;

public class AuthError extends RuntimeException {
    public final int status;

    public AuthError(int status, String code) {
        super(code);
        this.status = status;
    }

    public static AuthError denied() {
        return new AuthError(401, "UNAUTHENTICATED");
    }

    public static AuthError invalid() {
        return new AuthError(400, "INVALID_REQUEST");
    }

    public static AuthError unavailable() {
        return new AuthError(503, "AUTH_UNAVAILABLE");
    }
}
