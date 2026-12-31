package com.codechallenge.submission.submission_service.submission;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
class SubmissionStore {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;

    JdbcTemplate db() {
        return db;
    }

    TransactionTemplate tx() {
        return tx;
    }

    private final ObjectMapper mapper;

    SubmissionStore(JdbcTemplate db, PlatformTransactionManager manager, ObjectMapper mapper) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
        this.mapper = mapper;
    }

    String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw Submission.invalid();
        }
    }

    <T> T read(String value, Class<T> type) {
        try {
            return mapper.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw Submission.unavailable();
        }
    }

    String fingerprint(Object value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(json(value).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    void pin(Submission.Config config) {
        config.validate();
        db.update(
                "INSERT INTO judging_config_version VALUES (?,?::jsonb) ON CONFLICT DO NOTHING",
                config.configId(),
                json(config));
        if (!Boolean.TRUE.equals(db.queryForObject(
                "SELECT config = ?::jsonb FROM judging_config_version WHERE config_id=?",
                Boolean.class,
                json(config),
                config.configId()))) throw new Submission.Failure(409, "CONFIG_CHANGED");
    }

    UUID enqueue(UUID receipt, UUID operation, UUID batch, int base, String config, Submission.Scoring scoring) {
        UUID run = UUID.randomUUID();
        db.update(
                """
                INSERT INTO judging_run(judging_run_id,receipt_id,run_no,rejudge_batch_id,base_version,
                    config_id,scoring_snapshot)
                SELECT ?,?,coalesce(max(run_no),0)+1,?,?,?,?::jsonb FROM judging_run WHERE receipt_id=?
                """,
                run,
                receipt,
                batch,
                base,
                config,
                json(scoring),
                receipt);
        event("JudgingRunRequested", operation, receipt, run, null, null);
        return run;
    }

    void register(String lab, UUID op, java.util.List<UUID> receipts) {
        db.update(
                """
                INSERT INTO lab_score_operation(lab_id,operation_id,affected_receipt_ids,fingerprint,state)
                VALUES (?,?,?::jsonb,?,'REGISTERING') ON CONFLICT DO NOTHING
                """,
                lab,
                op,
                json(receipts),
                fingerprint(receipts));
        if (!Boolean.TRUE.equals(db.queryForObject(
                """
                SELECT fingerprint=? AND state='REGISTERING' FROM lab_score_operation
                WHERE lab_id=? AND operation_id=?
                """,
                Boolean.class,
                fingerprint(receipts),
                lab,
                op))) throw new Submission.Failure(409, "SOURCE_CHANGED");
    }

    void transition(String lab, UUID operation, String state, Long seq) {
        int changed = db.update(
                """
                UPDATE lab_score_operation SET state=?,source_seq=?
                WHERE lab_id=? AND operation_id=? AND state IN ('REGISTERING','PENDING')
                """,
                state,
                seq,
                lab,
                operation);
        if (changed != 1) throw new Submission.Failure(409, "OPERATION_CLOSED");
    }

    Long nextSource(String lab) {
        return lab == null
                ? null
                : db.queryForObject(
                        """
                INSERT INTO lab_source VALUES (?,1) ON CONFLICT(lab_id)
                DO UPDATE SET source_seq=lab_source.source_seq+1 RETURNING source_seq
                """,
                        Long.class,
                        lab);
    }

    void event(String type, UUID operation, UUID receipt, UUID run, Integer version, Long seq) {
        db.update(
                """
                INSERT INTO submission_outbox(event_id,event_type,operation_id,receipt_id,judging_run_id,
                    result_version,source_seq) VALUES (?,?,?,?,?,?,?)
                """,
                UUID.randomUUID(),
                type,
                operation,
                receipt,
                run,
                version,
                seq);
    }

    // Reference selection for reconciling the source with Learning. No gradebook writes.
    java.util.Optional<Submission.Candidate> best(UUID user, String lab, String item) {
        return db
                .query(
                        """
                SELECT receipt_id,receipt_seq,received_at,numerator,denominator FROM grade_source
                WHERE user_id=? AND lab_id=? AND lab_item_id=? AND eligible_for_grade
                    AND state='FINISHED' AND result_version_no IS NOT NULL AND raw_score IS NOT NULL
                """,
                        (rs, i) -> new Submission.Candidate(
                                rs.getObject(1, UUID.class),
                                rs.getLong(2),
                                rs.getTimestamp(3).toInstant(),
                                rs.getBigDecimal(4),
                                rs.getInt(5)),
                        user,
                        lab,
                        item)
                .stream()
                .min(java.util.Comparator.naturalOrder());
    }

    Instant now() {
        return db.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class)
                .toInstant();
    }
}
