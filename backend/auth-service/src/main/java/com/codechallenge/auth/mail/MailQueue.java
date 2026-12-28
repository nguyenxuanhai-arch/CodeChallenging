package com.codechallenge.auth.mail;

import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.security.Tokens;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MailQueue {
    private final JdbcTemplate db;
    private final ProofMailer mail;

    private record Job(UUID user, String email, String purpose) {
        @Override
        public String toString() {
            return "Job[redacted]";
        }
    }

    public void enqueueReset(UUID user) {
        String purpose = "RESET";
        db.update("delete from auth_v1.proof where user_id=? and purpose=?", user, purpose);
        db.update("insert into auth_v1.mail_queue(user_id,purpose) values(?,?) on conflict do nothing", user, purpose);
    }

    private void deliverRegistration() {
        db.update("delete from auth_v1.pending_registration where expires_at<=clock_timestamp()");
        var jobs = db.query(
                "select email_key,browser_verifier from auth_v1.pending_registration r join auth_v1.account a using(user_id) "
                        + "where a.state='PENDING' and proof_verifier is null and ready_at<=now() and expires_at>clock_timestamp() "
                        + "order by ready_at limit 1 for update of r skip locked",
                (r, n) -> new RegistrationMail(r.getString(1), r.getString(2)));
        if (jobs.isEmpty()) return;
        var job = jobs.getFirst();
        String raw = Tokens.issue();
        try {
            mail.send(job.email(), "VERIFY", raw);
        } catch (AuthError error) {
            db.update(
                    "update auth_v1.pending_registration set ready_at=now()+interval '1 minute' where browser_verifier=?",
                    job.browser());
            return;
        }
        db.update(
                "update auth_v1.pending_registration set proof_verifier=? where browser_verifier=?",
                Tokens.hash(raw),
                job.browser());
    }

    private record RegistrationMail(String email, String browser) {
        @Override
        public String toString() {
            return "RegistrationMail[redacted]";
        }
    }

    @Transactional
    public void deliver() {
        deliverRegistration();
        var jobs = db.query(
                "select user_id,email_key,purpose from auth_v1.mail_queue join auth_v1.account a using(user_id) where ready_at<=now() order by ready_at limit 1 for update skip locked",
                (r, n) -> new Job(r.getObject(1, UUID.class), r.getString(2), r.getString(3)));
        if (jobs.isEmpty()) return;
        var job = jobs.getFirst();
        String raw = Tokens.issue();
        if (job.email() != null) {
            try {
                mail.send(job.email(), job.purpose(), raw);
            } catch (AuthError error) {
                db.update(
                        "update auth_v1.mail_queue set ready_at=now()+interval '1 minute' where user_id=?", job.user());
                return;
            }
            db.update(
                    "insert into auth_v1.proof values(?,?,?,now()+interval '15 minutes') on conflict(user_id,purpose) do update set verifier=excluded.verifier,expires_at=excluded.expires_at",
                    Tokens.hash(raw),
                    job.user(),
                    job.purpose());
        }
        db.update("delete from auth_v1.mail_queue where user_id=?", job.user());
    }
}

@Configuration
@ConditionalOnProperty(name = "spring.mail.host")
@EnableScheduling
@RequiredArgsConstructor
class MailDelivery {
    private final MailQueue queue;

    @Scheduled(fixedDelay = 1000)
    public void sendNext() {
        queue.deliver();
    }
}
