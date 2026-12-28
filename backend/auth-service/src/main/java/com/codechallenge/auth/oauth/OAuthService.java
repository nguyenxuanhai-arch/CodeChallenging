package com.codechallenge.auth.oauth;

import com.codechallenge.auth.account.AccountService;
import com.codechallenge.auth.audit.AuditLog;
import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.security.Tokens;
import com.codechallenge.auth.session.application.SessionService;
import com.codechallenge.auth.session.domain.Grant;
import java.net.URI;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class OAuthService {
    private final JdbcTemplate db;
    private final SessionService sessions;
    private final AuditLog auditLog;
    private final OAuthProviders providers;
    private final AccountService accounts;

    public record Start(URI url, String browser) {
        @Override
        public String toString() {
            return "Start[redacted]";
        }
    }

    public record Flow(String provider, UUID session, String verifier, String nonce, String previousVerifier) {
        @Override
        public String toString() {
            return "Flow[redacted]";
        }
    }

    public Start start(String provider, String bearer, boolean link, String cookie) {
        UUID session = null;
        if (link) {
            var p = sessions.authenticate(bearer);
            if (!p.recent()) throw new AuthError(403, "REAUTH_REQUIRED");
            session = p.session();
        }
        String state = Tokens.issue(), browser = Tokens.issue(), verifier = Tokens.issue(), nonce = Tokens.issue();
        URI url = providers.authorize(provider, state, Tokens.hash(verifier), nonce);
        db.update("delete from auth_v1.oauth_flow where expires_at<=now()");
        db.update(
                "insert into auth_v1.oauth_flow values(?,?,?,?,?,?,now()+interval '5 minutes',?)",
                Tokens.hash(state),
                Tokens.hash(browser),
                provider,
                session,
                verifier,
                nonce,
                cookie == null ? null : Tokens.hash(cookie));
        return new Start(url, browser);
    }

    public Flow consume(String provider, String state, String browser) {
        if (browser == null || state.length() > 512) throw AuthError.invalid();
        return db
                .query(
                        "delete from auth_v1.oauth_flow where state_hash=? and browser_hash=? and provider=? and expires_at>clock_timestamp() returning session_id,verifier,nonce,previous_verifier",
                        (r, n) -> new Flow(
                                provider, r.getObject(1, UUID.class), r.getString(2), r.getString(3), r.getString(4)),
                        Tokens.hash(state),
                        Tokens.hash(browser),
                        provider)
                .stream()
                .findFirst()
                .orElseThrow(AuthError::invalid);
    }

    public Grant finish(Flow flow, OAuthProviders.Identity identity) {
        String provider = flow.provider().toUpperCase(java.util.Locale.ROOT);
        var owners = db.queryForList(
                "select user_id from auth_v1.auth_identity where provider=? and provider_subject=? and revoked_at is null for update",
                UUID.class,
                provider,
                identity.subject());
        UUID user;
        if (flow.session() != null) {
            var principal = sessions.requireSession(flow.session());
            if (!principal.recent()) throw AuthError.denied();
            user = principal.user();
            if (!owners.isEmpty()) throw conflict();
        } else {
            if (!owners.isEmpty()) return sessions.login(owners.getFirst(), flow.previousVerifier());
            if (identity.email() != null
                    && Boolean.TRUE.equals(db.queryForObject(
                            "select exists(select 1 from auth_v1.account where email_key=lower(?) and closed_at is null)",
                            Boolean.class,
                            identity.email()))) throw conflict();
            user = db.queryForObject(
                    "insert into auth_v1.account(state) values('ACTIVE') returning user_id", UUID.class);
            accounts.activate(user);
        }
        if (db.update(
                        "insert into auth_v1.auth_identity(user_id,provider,provider_subject) values(?,?,?) on conflict do nothing",
                        user,
                        provider,
                        identity.subject())
                != 1) throw conflict();
        auditLog.record(user, "LINK_" + provider, user);
        return flow.session() == null ? sessions.create(user) : null;
    }

    private AuthError conflict() {
        return new AuthError(409, "IDENTITY_CONFLICT");
    }
}
