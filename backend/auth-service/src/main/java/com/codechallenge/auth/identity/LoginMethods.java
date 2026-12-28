package com.codechallenge.auth.identity;

import com.codechallenge.auth.api.Page;
import com.codechallenge.auth.audit.AuditLog;
import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.session.application.SessionService;
import com.codechallenge.auth.session.domain.Principal;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class LoginMethods {
    private final JdbcTemplate db;
    private final SessionService sessions;
    private final AuditLog auditLog;

    record Method(UUID methodId, String provider, Instant linkedAt) {}

    void unlink(String bearer, String id) {
        Principal p = sessions.authenticate(bearer);
        if (!p.recent()) throw new AuthError(403, "REAUTH_REQUIRED");
        var methods = db.queryForList(
                "select provider from auth_v1.auth_identity where user_id=? and identity_id::text=? and revoked_at is null",
                String.class,
                p.user(),
                id);
        if (methods.isEmpty()) throw new AuthError(404, "METHOD_NOT_FOUND");
        if (db.queryForObject(
                        "select count(*) from auth_v1.auth_identity where user_id=? and revoked_at is null",
                        Integer.class,
                        p.user())
                <= 1) throw new AuthError(409, "LAST_LOGIN_METHOD");
        db.update(
                "update auth_v1.auth_identity set revoked_at=now() where user_id=? and identity_id::text=?",
                p.user(),
                id);
        if (methods.getFirst().equals("EMAIL")) {
            db.update("delete from auth_v1.auth_credential where user_id=?", p.user());
            db.update("delete from auth_v1.proof where user_id=?", p.user());
            db.update("update auth_v1.account set email_key=null,email_verified_at=null where user_id=?", p.user());
        }
        db.update("update auth_v1.account set auth_revision=auth_revision+1 where user_id=?", p.user());
        auditLog.record(p.user(), "UNLINK", UUID.fromString(id));
    }

    Page<Method> list(String bearer, int limit, String cursor) {
        Principal p = sessions.authenticate(bearer);
        if (limit < 1 || limit > 100) throw AuthError.invalid();
        UUID after = null;
        if (cursor != null) {
            try {
                after = UUID.fromString(cursor);
            } catch (IllegalArgumentException e) {
                throw AuthError.invalid();
            }
            String sql =
                    "select count(*) from auth_v1.auth_identity where revoked_at is null and user_id=? and identity_id=?";
            if (db.queryForObject(sql, Integer.class, p.user(), after) != 1) throw AuthError.invalid();
        }
        var rows = db.query(
                "select identity_id,provider,linked_at from auth_v1.auth_identity where user_id=? and revoked_at is null and (?::uuid is null or identity_id>?) order by identity_id limit ?",
                (r, n) -> new Method(
                        r.getObject(1, UUID.class),
                        r.getString(2),
                        r.getTimestamp(3).toInstant()),
                p.user(),
                after,
                after,
                limit + 1);
        return rows.size() > limit
                ? new Page<>(
                        rows.subList(0, limit), rows.get(limit - 1).methodId().toString())
                : new Page<>(rows, null);
    }
}
