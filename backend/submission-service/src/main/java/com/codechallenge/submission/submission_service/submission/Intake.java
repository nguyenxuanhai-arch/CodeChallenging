package com.codechallenge.submission.submission_service.submission;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Service;

@Service
class Intake {
    private final SubmissionStore store;
    private final Peers peers;

    Intake(SubmissionStore store, Peers peers) {
        this.store = store;
        this.peers = peers;
    }

    private record Request(UUID operation, UUID receipt, String fingerprint, String state) {}

    Submission.Receipt accept(UUID user, String key, Submission.Input input) {
        input.validate();
        if (Submission.blank(key) || key.length() > 255) throw new Submission.Failure(400, "INVALID_KEY");
        var fingerprint = store.fingerprint(input);
        store.db()
                .update(
                        """
                INSERT INTO submission_request(operation_id,user_id,request_key,fingerprint,receipt_id,lab_item_id,state)
                VALUES (?,?,?,?,?,?,'REGISTERING') ON CONFLICT(user_id,request_key) DO NOTHING
                """,
                        UUID.randomUUID(),
                        user,
                        key,
                        fingerprint,
                        UUID.randomUUID(),
                        input.labItemId());
        try {
            if (input.labItemId() != null)
                store.tx().executeWithoutResult(status -> register(user, key, fingerprint, input));
            var result = store.tx().execute(status -> {
                var req = lock(user, key, fingerprint);
                return switch (req.state()) {
                    case "COMMITTED" -> replay(req.receipt(), user);
                    case "CANCELED_FINAL" -> null;
                    default -> receive(req, user, input, status);
                };
            });
            if (result == null) throw new Submission.Failure(409, "ADMISSION_EXPIRED");
            return result;
        } catch (EmptyResultDataAccessException e) {
            throw new Submission.Failure(409, "OPERATION_IN_PROGRESS");
        }
    }

    private Request lock(UUID user, String key, String fingerprint) {
        var req = store.db()
                .queryForObject(
                        """
                        SELECT * FROM submission_request WHERE user_id=? AND request_key=? FOR UPDATE SKIP LOCKED
                        """,
                        (rs, i) -> new Request(
                                rs.getObject("operation_id", UUID.class),
                                rs.getObject("receipt_id", UUID.class),
                                rs.getString("fingerprint"),
                                rs.getString("state")),
                        user,
                        key);
        if (!fingerprint.equals(req.fingerprint())) throw new Submission.Failure(409, "IDEMPOTENCY_MISMATCH");

        return req;
    }

    private void register(UUID user, String key, String fingerprint, Submission.Input input) {
        var req = lock(user, key, fingerprint);
        if (!"REGISTERING".equals(req.state())) return;
        if (Boolean.TRUE.equals(store.db()
                .queryForObject(
                        "SELECT admission IS NOT NULL FROM submission_request WHERE operation_id=?",
                        Boolean.class,
                        req.operation()))) return;
        var op = req.operation();
        var lab = input.labItemId() == null ? null : peers.permit(user, input, op, req.fingerprint());
        if (input.labItemId() != null) {
            if (lab == null) throw Submission.unavailable();
            lab.validate(op, user, input);
        }

        store.register(lab.labId(), op, List.of(req.receipt()));
        store.db().update("UPDATE submission_request SET admission=?::jsonb WHERE operation_id=?", store.json(lab), op);
    }

    private Submission.Receipt replay(UUID receipt, UUID user) {
        return store.db()
                .queryForObject(
                        """
                SELECT receipt_seq,received_at,context_snapshot->>'deadlineVersionId',eligible_for_grade
                FROM submission_receipt WHERE receipt_id=? AND user_id=?
                """,
                        (rs, i) -> new Submission.Receipt(
                                receipt,
                                rs.getLong(1),
                                rs.getTimestamp(2).toInstant(),
                                rs.getString(3),
                                rs.getBoolean(4)),
                        receipt,
                        user);
    }

    private Submission.Receipt receive(
            Request req, UUID user, Submission.Input input, org.springframework.transaction.TransactionStatus status) {
        var op = req.operation();
        var id = req.receipt();
        var lab = input.labItemId() == null
                ? null
                : store.read(
                        store.db()
                                .queryForObject(
                                        "SELECT admission FROM submission_request WHERE operation_id=?",
                                        String.class,
                                        op),
                        Submission.Admission.class);
        var config = peers.config(
                lab == null ? Peers.Purpose.PRACTICE : Peers.Purpose.LAB,
                input.problemVersionId(),
                input.language(),
                lab == null ? null : lab.gradingConfigId(),
                lab == null ? null : lab.testSuiteVersionId());
        if (!input.problemVersionId().equals(config.problemVersionId())
                || !input.language().equals(config.language())
                || lab != null
                        && (!lab.gradingConfigId().equals(config.gradingConfigId())
                                || !lab.testSuiteVersionId().equals(config.testSuiteVersionId())))
            throw Submission.unavailable();
        store.pin(config);
        var scoring = lab == null ? new Submission.Scoring("ALL_OR_NOTHING", BigDecimal.ONE, List.of()) : lab.scoring();
        scoring.validate(config.testCount());
        if (lab != null) {
            peers.pending(lab.labId(), op, List.of(id), store.fingerprint(List.of(id)));
            store.transition(lab.labId(), op, "PENDING", null);
            store.db()
                    .update(
                            "UPDATE submission_request SET admission=?::jsonb,state='PENDING' WHERE operation_id=?",
                            store.json(lab),
                            op);
        }
        var snapshot = UUID.randomUUID();
        if (lab != null) {
            store.db().update("INSERT INTO lab_source VALUES (?,0) ON CONFLICT DO NOTHING", lab.labId());
            store.db()
                    .queryForObject(
                            "SELECT source_seq FROM lab_source WHERE lab_id=? FOR UPDATE", Long.class, lab.labId());
        }
        var savepoint = status.createSavepoint();
        store.db()
                .update(
                        """
                INSERT INTO code_snapshot(code_snapshot_id,user_id,problem_version_id,language,code_payload)
                VALUES (?,?,?,?,?)
                """,
                        snapshot,
                        user,
                        input.problemVersionId(),
                        input.language(),
                        input.sourceCode());
        store.db()
                .update(
                        """
                INSERT INTO submission_receipt(receipt_id,user_id,code_snapshot_id,problem_id,problem_version_id,
                    initial_config_id,admission_id,lab_id,lab_item_id,context_snapshot,received_at,eligible_for_grade)
                VALUES (?,?,?,?,?,?,?,?,?,?::jsonb,clock_timestamp(),false)
                """,
                        id,
                        user,
                        snapshot,
                        config.problemId(),
                        input.problemVersionId(),
                        config.configId(),
                        lab == null ? null : lab.admissionId(),
                        lab == null ? null : lab.labId(),
                        input.labItemId(),
                        lab == null ? "{}" : store.json(lab));
        UUID run = store.enqueue(id, op, null, 0, config.configId(), scoring);
        if (lab != null) store.event("LabSubmissionReceived", op, id, run, null, store.nextSource(lab.labId()));
        // Sample database time after potentially blocking writes, immediately before confirming the receipt.
        var now = store.now();
        boolean eligible;
        try {
            eligible = lab != null && lab.eligible(now);
        } catch (Submission.Failure expired) {
            status.rollbackToSavepoint(savepoint);
            store.transition(lab.labId(), op, "CANCELED_FINAL", null);
            status.releaseSavepoint(savepoint);
            store.db().update("UPDATE submission_request SET state='CANCELED_FINAL' WHERE operation_id=?", op);
            return null;
        }
        status.releaseSavepoint(savepoint);
        store.db()
                .update(
                        "UPDATE submission_receipt SET received_at=?,eligible_for_grade=? WHERE receipt_id=?",
                        Timestamp.from(now),
                        eligible,
                        id);
        store.db().update("UPDATE submission_request SET state='COMMITTED' WHERE operation_id=?", op);
        if (lab != null && !eligible) store.transition(lab.labId(), op, "CANCELED_FINAL", null);
        return replay(id, user);
    }
}
