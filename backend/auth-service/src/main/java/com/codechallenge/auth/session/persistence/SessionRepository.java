package com.codechallenge.auth.session.persistence;

import com.codechallenge.auth.api.Page;
import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.session.domain.Principal;
import com.codechallenge.auth.session.domain.Summary;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;

@org.springframework.stereotype.Repository
@RequiredArgsConstructor
public class SessionRepository {
    private final JdbcTemplate db;
    private static final String ACTIVE =
            " from auth_v1.auth_session s join auth_v1.account a using(user_id) where a.state='ACTIVE' and s.auth_revision=a.auth_revision and s.revoked_at is null and s.expires_at>clock_timestamp() ";

    public Principal byAccess(String hash) {
        return resolve("s.access_verifier=? and s.access_until>clock_timestamp()", hash);
    }

    public Principal byRefresh(String hash) {
        return resolve("s.refresh_verifier=?", hash);
    }

    public Instant accessExpiry(UUID id) {
        return db.queryForObject(
                "select access_until from auth_v1.auth_session where session_id=?",
                (r, n) -> r.getTimestamp(1).toInstant(),
                id);
    }

    public Principal byId(UUID id) {
        return resolve("s.session_id=?", id);
    }

    private Principal resolve(String condition, Object key) {
        var row = db
                .query(
                        "select user_id,session_id,reauthenticated_at>clock_timestamp()-interval '5 minutes' recent"
                                + ACTIVE + " and " + condition + " for update of a,s",
                        (r, n) -> new Principal(
                                r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getBoolean(3), List.of()),
                        key)
                .stream()
                .findFirst()
                .orElseThrow(AuthError::denied);
        var roles = db.queryForList(
                "select system_role from auth_v1.account_role where user_id=? and revoked_at is null",
                String.class,
                row.user());
        return new Principal(row.user(), row.session(), row.recent(), roles);
    }

    public boolean reauthenticate(UUID user, String previousVerifier, UUID session) {
        var previous = db.queryForList(
                "select session_id" + ACTIVE + " and user_id=? and s.refresh_verifier=? for update of a,s",
                UUID.class,
                user,
                previousVerifier);
        if (!previous.isEmpty()) {
            db.update(
                    "update auth_v1.auth_session set reauthenticated_at=clock_timestamp() where session_id=?", session);
            return true;
        }
        return false;
    }

    public Instant insert(UUID user, UUID id, String accessHash, String refreshHash) {
        return db
                .query(
                        "insert into auth_v1.auth_session(session_id,user_id,auth_revision,access_verifier,refresh_verifier,access_until,expires_at) select ?,user_id,auth_revision,?,?,now()+interval '15 minutes',now()+interval '30 days' from auth_v1.account where user_id=? and state='ACTIVE' returning access_until",
                        (r, n) -> r.getTimestamp(1).toInstant(),
                        id,
                        accessHash,
                        refreshHash,
                        user)
                .stream()
                .findFirst()
                .orElseThrow(AuthError::denied);
    }

    public Instant rotate(UUID id, String accessHash, String refreshHash) {
        return db.queryForObject(
                        "update auth_v1.auth_session set access_verifier=?,refresh_verifier=?,access_until=least(expires_at,now()+interval '15 minutes') where session_id=? returning access_until",
                        Timestamp.class,
                        accessHash,
                        refreshHash,
                        id)
                .toInstant();
    }

    public boolean revoke(UUID owner, String id) {
        return db.update(
                        "update auth_v1.auth_session set revoked_at=coalesce(revoked_at,now()) where user_id=? and session_id::text=?",
                        owner,
                        id)
                > 0;
    }

    public Page<Summary> list(Principal p, int limit, String cursor) {
        if (limit < 1 || limit > 100) throw AuthError.invalid();
        UUID after = null;
        if (cursor != null) {
            try {
                after = UUID.fromString(cursor);
            } catch (IllegalArgumentException e) {
                throw AuthError.invalid();
            }
            String sql = "select count(*)" + ACTIVE + " and user_id=? and session_id=?";
            if (db.queryForObject(sql, Integer.class, p.user(), after) != 1) throw AuthError.invalid();
        }
        var rows = db.query(
                "select session_id,issued_at,expires_at" + ACTIVE
                        + " and user_id=? and (?::uuid is null or session_id>?) order by session_id limit ?",
                (r, n) -> new Summary(
                        r.getObject(1, UUID.class),
                        r.getTimestamp(2).toInstant(),
                        r.getTimestamp(3).toInstant(),
                        p.session().equals(r.getObject(1))),
                p.user(),
                after,
                after,
                limit + 1);
        return rows.size() > limit
                ? new Page<>(
                        rows.subList(0, limit), rows.get(limit - 1).sessionId().toString())
                : new Page<>(rows, null);
    }
}
