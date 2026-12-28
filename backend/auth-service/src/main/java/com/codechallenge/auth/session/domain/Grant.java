package com.codechallenge.auth.session.domain;

public record Grant(Session session, String refresh) {
    @Override
    public String toString() {
        return "Grant[redacted]";
    }
}
