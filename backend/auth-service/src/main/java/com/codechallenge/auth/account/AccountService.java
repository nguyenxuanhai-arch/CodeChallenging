package com.codechallenge.auth.account;

import com.codechallenge.auth.audit.AuditLog;
import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.mail.MailQueue;
import com.codechallenge.auth.security.Tokens;
import com.codechallenge.auth.session.application.SessionService;
import com.codechallenge.auth.session.domain.Grant;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class AccountService {
    private final JdbcTemplate db;
    private final SessionService sessions;
    private final AuditLog auditLog;
    private final MailQueue mail;
    private final Pbkdf2PasswordEncoder passwords = new Pbkdf2PasswordEncoder(
            "", 16, 600000, Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
    private final String dummy = passwords.encode(Tokens.issue());

    private record Credential(UUID user, String hash) {
        @Override
        public String toString() {
            return "Credential[redacted]";
        }
    }

    private String key(String email) {
        return email.toLowerCase(Locale.ROOT);
    }

    public String register(String email, String password) {
        String hash = passwords.encode(password);
        String browser = Tokens.issue();
        var ids = db.queryForList(
                "insert into auth_v1.account(email_key,state) values(?,'PENDING') on conflict(lower(email_key)) where closed_at is null do update set email_key=excluded.email_key where account.state='PENDING' returning user_id",
                UUID.class,
                key(email));
        if (!ids.isEmpty()) {
            db.update(
                    "insert into auth_v1.pending_registration(browser_verifier,user_id,password_hash) values(?,?,?)",
                    Tokens.hash(browser),
                    ids.getFirst(),
                    hash);
        }
        return browser;
    }

    public void verifyEmail(String proof, String browser) {
        if (browser == null || browser.isBlank()) throw badProof();
        // Serialize competing confirmations on the account before consuming any candidate.
        var candidate = db
                .query(
                        "select a.user_id,r.password_hash from auth_v1.account a join auth_v1.pending_registration r using(user_id) "
                                + "where r.browser_verifier=? and r.proof_verifier=? and r.expires_at>clock_timestamp() "
                                + "and a.state='PENDING' for update of a",
                        (r, n) -> new Credential(r.getObject(1, UUID.class), r.getString(2)),
                        Tokens.hash(browser),
                        Tokens.hash(proof))
                .stream()
                .findFirst()
                .orElseThrow(AccountService::badProof);
        UUID user = candidate.user();
        if (db.update(
                        "delete from auth_v1.pending_registration where user_id=? and browser_verifier=? and expires_at>clock_timestamp()",
                        user,
                        Tokens.hash(browser))
                != 1) throw badProof();
        db.update("delete from auth_v1.pending_registration where user_id=?", user);
        db.update("insert into auth_v1.auth_credential(user_id,password_hash) values(?,?)", user, candidate.hash());
        db.update("update auth_v1.account set state='ACTIVE',email_verified_at=now() where user_id=?", user);
        db.update(
                "insert into auth_v1.auth_identity(user_id,provider,provider_subject) select user_id,'EMAIL',email_key from auth_v1.account where user_id=?",
                user);
        activate(user);
    }

    public void reset(String email) {
        db.queryForList(
                        "select user_id from auth_v1.account where email_key=? and email_verified_at is not null and state='ACTIVE' for update",
                        UUID.class,
                        key(email))
                .forEach(id -> mail.enqueueReset(id));
    }

    public void confirmReset(String proof, String password) {
        var user = db
                .queryForList(
                        "delete from auth_v1.proof where verifier=? and purpose='RESET' and expires_at>clock_timestamp() returning user_id",
                        UUID.class,
                        Tokens.hash(proof))
                .stream()
                .findFirst()
                .orElseThrow(AccountService::badProof);
        replace(user, password);
    }

    public static AuthError badProof() {
        return new AuthError(422, "INVALID_PROOF");
    }

    public void activate(UUID user) {
        db.update(
                "insert into auth_v1.profile_outbox(user_id,source_trace_id,request_id) values(?,?,?)",
                user,
                org.slf4j.MDC.get("traceId"),
                org.slf4j.MDC.get("requestId"));
        auditLog.record(user, "ACTIVATE", user);
    }

    private void replace(UUID user, String password) {
        if (db.update(
                        "update auth_v1.account set auth_revision=auth_revision+1 where user_id=? and state='ACTIVE' and email_verified_at is not null",
                        user)
                != 1) throw badProof();
        db.update(
                "update auth_v1.auth_credential set password_hash=?, changed_at=now() where user_id=?",
                passwords.encode(password),
                user);
        db.update("delete from auth_v1.proof where user_id=?", user);
        db.update("delete from auth_v1.mail_queue where user_id=?", user);
        auditLog.record(user, "PASSWORD_CHANGED", user);
    }

    public void change(String bearer, String current, String password) {
        UUID user = sessions.authenticate(bearer).user();
        var hashes = db.queryForList(
                "select password_hash from auth_v1.auth_credential where user_id=?", String.class, user);
        if (hashes.isEmpty() || !passwords.matches(current, hashes.getFirst()))
            throw new AuthError(422, "INVALID_PASSWORD");
        replace(user, password);
    }

    public Grant login(String email, String password) {
        return login(email, password, null);
    }

    public Grant login(String email, String password, String cookie) {
        var result = db.query(
                "select user_id,password_hash from auth_v1.account join auth_v1.auth_credential using(user_id) where email_key=? and state='ACTIVE' and email_verified_at is not null for update of account",
                (r, n) -> new Credential(r.getObject(1, UUID.class), r.getString(2)),
                key(email));
        if (!passwords.matches(
                        password, result.isEmpty() ? dummy : result.getFirst().hash())
                || result.isEmpty()) throw AuthError.denied();
        return sessions.login(result.getFirst().user(), cookie == null ? null : Tokens.hash(cookie));
    }
}
