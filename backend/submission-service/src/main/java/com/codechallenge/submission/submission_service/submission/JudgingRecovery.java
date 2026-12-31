package com.codechallenge.submission.submission_service.submission;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "judging.recovery.enabled", havingValue = "true")
class JudgingRecovery {
    private final JdbcTemplate db;
    private final int staleSeconds;
    private final AtomicLong missingManifest;
    private final AtomicLong queued;
    private final AtomicLong exhausted;
    private final AtomicLong oldest;

    JudgingRecovery(
            JdbcTemplate db, MeterRegistry metrics, @Value("${judging.recovery.stale-seconds}") int staleSeconds) {
        if (staleSeconds <= 0) throw new IllegalArgumentException("Expected a positive queue age");
        this.db = db;
        this.staleSeconds = staleSeconds;
        missingManifest = metrics.gauge("judging.queued.missing.manifest", new AtomicLong());
        queued = metrics.gauge("judging.queued.stale", new AtomicLong());
        exhausted = metrics.gauge("judging.outbox.exhausted", new AtomicLong());
        oldest = metrics.gauge("judging.outbox.oldest.seconds", new AtomicLong());
    }

    @Scheduled(fixedDelayString = "${judging.recovery.poll-ms:1000}")
    void scan() {
        // A separate transaction per expired lease keeps the lock window short.
        var expired = db.queryForList(
                """
                SELECT a.attempt_id FROM judging_attempt a JOIN judging_run r USING(judging_run_id)
                LEFT JOIN rejudge_batch b ON b.batch_id=r.rejudge_batch_id
                WHERE a.state='RUNNING' AND r.state='RUNNING' AND a.expires_at<=statement_timestamp()
                  AND (r.rejudge_batch_id IS NULL OR b.state='RUNNING')
                ORDER BY expires_at LIMIT 50
                """,
                java.util.UUID.class);
        for (var attempt : expired) {
            db.queryForObject("SELECT recover_expired(?)", Boolean.class, attempt);
        }
        // A broker backlog alone does not justify execution retries.
        missingManifest.set(db.queryForObject("SELECT count(*) FROM judging_reconciliation", Long.class));
        queued.set(db.queryForObject(
                """
                SELECT count(*) FROM judging_run r
                JOIN submission_outbox o USING(judging_run_id)
                WHERE r.state='QUEUED' AND o.event_type='JudgingRunRequested'
                  AND o.published_at <= statement_timestamp()-make_interval(secs=>?)
                  AND o.dispatch_no=1+(SELECT count(*) FROM judging_attempt a
                      WHERE a.judging_run_id=r.judging_run_id)
                """,
                Long.class,
                staleSeconds));
        db.query(
                """
                SELECT count(*) FILTER (WHERE delivery_failures=6),
                    coalesce(extract(epoch FROM statement_timestamp()-min(o.created_at)),0)
                FROM submission_outbox o JOIN judging_run r USING(judging_run_id)
                WHERE r.state='QUEUED' AND published_at IS NULL AND event_type='JudgingRunRequested'
                """,
                rs -> {
                    exhausted.set(rs.getLong(1));
                    oldest.set(rs.getLong(2));
                });
    }
}
