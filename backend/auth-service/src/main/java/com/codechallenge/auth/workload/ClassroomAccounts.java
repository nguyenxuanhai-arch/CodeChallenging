package com.codechallenge.auth.workload;

import com.codechallenge.auth.error.AuthError;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ClassroomAccounts {
    private final WorkloadTokens tokens;
    private final JdbcClient db;

    ClassroomAccounts(WorkloadTokens tokens, JdbcClient db) {
        this.tokens = tokens;
        this.db = db;
    }

    @GetMapping("/internal/v1/accounts/{userId}/classroom-eligibility")
    Map<String, Boolean> eligible(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable UUID userId,
            jakarta.servlet.http.HttpServletRequest request) {
        tokens.requireClassroomAccountInspector(authorization);
        if (request.getQueryString() != null) throw AuthError.invalid();
        boolean active = db.sql("SELECT EXISTS(SELECT 1 FROM auth_v1.account WHERE user_id = ? AND state = 'ACTIVE')")
                .param(userId)
                .query(Boolean.class)
                .single();
        return Map.of("active", active);
    }
}
