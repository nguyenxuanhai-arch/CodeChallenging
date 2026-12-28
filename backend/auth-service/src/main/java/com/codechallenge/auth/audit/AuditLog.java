package com.codechallenge.auth.audit;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;

@org.springframework.stereotype.Component
@RequiredArgsConstructor
public class AuditLog {
    private final JdbcTemplate db;

    public void record(UUID user, String action, UUID target) {
        db.update("insert into auth_v1.audit_event(actor,action,target) values(?,?,?)", user, action, target);
    }
}
