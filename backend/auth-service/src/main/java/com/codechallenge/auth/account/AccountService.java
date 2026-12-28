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

    public void register(String email, String password) {
        String hash = passwords.encode(password);
        var ids = db.queryForList(
                "insert into auth_v1.account(email_key,state) values(?,'PENDING') on conflict(lower(email_key)) where closed_at is null do update set created_at=now() where account.state='PENDING' and account.created_at<now()-interval '15 minutes' returning user_id",
                UUID.class,
                key(email));
        if (ids.isEmpty()) return;
        UUID user = ids.getFirst();
        db.update(
                "insert into auth_v1.auth_credential(user_id,password_hash) values(?,?) on conflict(user_id) do update set password_hash=excluded.password_hash,changed_at=now()",
                user,
                hash);
        mail.enqueue(user, "VERIFY");
    }

    public void reset(String email) {
        db.queryForList(
                        "select user_id from auth_v1.account where email_key=? and email_verified_at is not null and state='ACTIVE' for update",
                        UUID.class,
                        key(email))
                .forEach(id -> mail.enqueue(id, "RESET"));
    }

    public void confirm(String proof, String password) {
        boolean verify = password == null;
        var user = db
                .query(
                        "delete from auth_v1.proof where verifier=? and purpose=? and expires_at>clock_timestamp() returning user_id",
                        (r, n) -> r.getObject(1, UUID.class),
                        Tokens.hash(proof),
                        verify ? "VERIFY" : "RESET")
                .stream()
                .findFirst()
                .orElseThrow(AccountService::badProof);
        if (verify) {
            if (db.update(
                            "update auth_v1.account set state='ACTIVE',email_verified_at=now() where user_id=? and state='PENDING'",
                            user)
                    != 1) throw badProof();
            db.update(
                    "insert into auth_v1.auth_identity(user_id,provider,provider_subject) select user_id,'EMAIL',email_key from auth_v1.account where user_id=?",
                    user);
            activate(user);
        } else replace(user, password);
    }

    public static AuthError badProof() {
        return new AuthError(422, "INVALID_PROOF");
    }

    public void activate(UUID user) {
        db.update("insert into auth_v1.profile_outbox(user_id) values(?)", user);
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
