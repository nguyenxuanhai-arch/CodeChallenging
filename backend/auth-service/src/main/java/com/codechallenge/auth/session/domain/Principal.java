package com.codechallenge.auth.session.domain;

import java.util.List;
import java.util.UUID;

public record Principal(UUID user, UUID session, boolean recent, List<String> roles) {}
