package com.codechallenge.auth.session.application;

import com.codechallenge.auth.api.Page;
import com.codechallenge.auth.audit.AuditLog;
import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.security.Tokens;
import com.codechallenge.auth.session.domain.Grant;
import com.codechallenge.auth.session.domain.Principal;
import com.codechallenge.auth.session.domain.Session;
import com.codechallenge.auth.session.domain.Summary;
import com.codechallenge.auth.session.persistence.SessionRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class SessionService {
    private final SessionRepository repository;
    private final AuditLog auditLog;

    public Principal authenticate(String bearer) {
        if (bearer == null || !bearer.startsWith("Bearer ")) throw AuthError.denied();
        return repository.byAccess(Tokens.hash(bearer.substring(7)));
    }

    public Instant accessExpiry(UUID id) {
        return repository.accessExpiry(id);
    }

    public Principal requireSession(UUID id) {
        return repository.byId(id);
    }

    public Grant login(UUID user, String previousVerifier) {
        Grant grant = create(user);
        if (previousVerifier != null
                && repository.reauthenticate(
                        user, previousVerifier, grant.session().sessionId()))
            auditLog.record(user, "REAUTHENTICATED", grant.session().sessionId());
        return grant;
    }

    public Grant create(UUID user) {
        UUID id = UUID.randomUUID();
        String access = Tokens.issue(), refresh = Tokens.issue();
        Instant until = repository.insert(user, id, Tokens.hash(access), Tokens.hash(refresh));
        auditLog.record(user, "LOGIN", id);
        return new Grant(new Session(user, id, access, until), refresh);
    }

    public Grant refresh(String cookie) {
        if (cookie == null) throw AuthError.denied();
        Principal p = repository.byRefresh(Tokens.hash(cookie));
        String access = Tokens.issue(), refresh = Tokens.issue();
        Instant until = repository.rotate(p.session(), Tokens.hash(access), Tokens.hash(refresh));
        return new Grant(new Session(p.user(), p.session(), access, until), refresh);
    }

    public void revoke(String bearer, String id) {
        Principal p = authenticate(bearer);
        if (!repository.revoke(p.user(), id)) throw new AuthError(404, "SESSION_NOT_FOUND");
        auditLog.record(p.user(), "REVOKE", UUID.fromString(id));
    }

    public Page<Summary> list(String bearer, int limit, String cursor) {
        return repository.list(authenticate(bearer), limit, cursor);
    }
}
