package com.codechallenge.auth.session.domain;

import java.time.Instant;
import java.util.UUID;

public record Summary(UUID sessionId, Instant issuedAt, Instant expiresAt, boolean current) {}
