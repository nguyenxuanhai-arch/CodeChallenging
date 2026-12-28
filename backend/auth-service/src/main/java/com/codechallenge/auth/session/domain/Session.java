package com.codechallenge.auth.session.domain;

import java.time.Instant;
import java.util.UUID;

public record Session(UUID userId, UUID sessionId, String accessToken, Instant expiresAt) {
    @Override
    public String toString() {
        return "Session[redacted]";
    }
}
