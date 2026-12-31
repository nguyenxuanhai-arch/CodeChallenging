package com.codechallenge.submission.submission_service.submission;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class Rejudges {
    private final SubmissionStore store;
    private final Peers peers;
    private final Results results;

    Rejudges(SubmissionStore store, Peers peers, Results results) {
        this.store = store;
        this.peers = peers;
        this.results = results;
    }

    private record Target(
            UUID id,
            String problem,
            String language,
            String lab,
            String admission,
            int version,
            String scoring,
            String original) {}

    UUID create(UUID admin, String key, Submission.Rejudge request) {
        if (Submission.blank(key) || key.length() > 255) throw new Submission.Failure(400, "INVALID_KEY");
        var explicit = request.receiptIds();
        if (Submission.blank(request.configId())
                || Submission.blank(request.reason())
                || request.reason().length() > 500
                || (explicit == null) == (request.sourceConfigId() == null)
                || request.sourceConfigId() != null && Submission.blank(request.sourceConfigId())
                || explicit != null
                        && (explicit.isEmpty()
                                || explicit.stream().anyMatch(java.util.Objects::isNull)
                                || explicit.stream().distinct().count() != explicit.size())) throw Submission.invalid();
        return store.tx().execute(status -> {
            var fingerprint = store.fingerprint(request);
            if (!Boolean.TRUE.equals(store.db()
                    .queryForObject(
                            "SELECT pg_try_advisory_xact_lock(hashtextextended(?,0))",
                            Boolean.class,
                            admin + ":" + key))) throw new Submission.Failure(409, "OPERATION_IN_PROGRESS");
            var prior = store.db()
                    .queryForList(
                            "SELECT batch_id,fingerprint FROM rejudge_batch WHERE created_by=? AND request_key=?",
                            admin,
                            key);
            if (!prior.isEmpty()) {
                if (!fingerprint.equals(prior.getFirst().get("fingerprint")))
                    throw new Submission.Failure(409, "IDEMPOTENCY_MISMATCH");
                return (UUID) prior.getFirst().get("batch_id");
            }
            var ids = explicit == null ? affected(request.sourceConfigId()) : explicit;
            if (ids.isEmpty()) throw Submission.missing();
            UUID batch = UUID.randomUUID();
            boolean first = true;
            for (UUID id : ids.stream().sorted().toList()) {
                var rows = store.db()
                        .query(
                                """
                        SELECT p.problem_version_id,s.language,p.lab_id,p.admission_id,v.result_version_no,
                            r.scoring_snapshot,c.config
                        FROM submission_receipt p JOIN code_snapshot s USING(code_snapshot_id)
                        LEFT JOIN submission_result_version v ON v.receipt_id=p.receipt_id AND v.superseded_at IS NULL
                        JOIN judging_run r ON r.receipt_id=p.receipt_id AND (v.judging_run_id=r.judging_run_id
                          OR (v.judging_run_id IS NULL AND r.run_no=1 AND r.state='SYSTEM_ERROR'))
                        JOIN judging_config_version c ON c.config_id=r.config_id
                        WHERE p.receipt_id=? AND v.superseded_at IS NULL FOR UPDATE OF p
                        """,
                                (rs, i) -> new Target(
                                        id,
                                        rs.getString(1),
                                        rs.getString(2),
                                        rs.getString(3),
                                        rs.getString(4),
                                        rs.getInt(5),
                                        rs.getString(6),
                                        rs.getString(7)),
                                id);
                if (rows.isEmpty()) {
                    if (request.sourceConfigId() != null) throw new Submission.Failure(409, "SOURCE_NOT_READY");
                    throw Submission.missing();
                }
                var target = rows.getFirst();
                var config = peers.config(
                        Peers.Purpose.REJUDGE, target.problem(), target.language(), request.configId(), null);
                var scoring = store.read(target.scoring(), Submission.Scoring.class);
                var original = store.read(target.original(), Submission.Config.class);
                if (!request.configId().equals(config.configId())
                        || !target.problem().equals(config.problemVersionId())
                        || !original.problemId().equals(config.problemId())
                        || !target.language().equals(config.language())
                        || target.lab() != null && original.testCount() != config.testCount())
                    throw Submission.invalid();
                if (request.sourceConfigId() != null && !original.configId().equals(request.sourceConfigId()))
                    throw new Submission.Failure(409, "SOURCE_CHANGED");
                if (explicit != null && !original.testSuiteVersionId().equals(config.testSuiteVersionId()))
                    throw new Submission.Failure(409, "FULL_SCOPE_REQUIRED");
                scoring.validate(config.testCount());
                store.pin(config);
                if (first) {
                    store.db()
                            .update(
                                    """
                            INSERT INTO rejudge_batch(batch_id,created_by,request_key,fingerprint,change_reason,target_config_id,source_config_id,state)
                            VALUES (?,?,?,?,?,?,?,'RUNNING')
                            """,
                                    batch,
                                    admin,
                                    key,
                                    fingerprint,
                                    request.reason(),
                                    request.configId(),
                                    request.sourceConfigId());
                    first = false;
                }
                store.enqueue(id, batch, batch, target.version(), config.configId(), scoring);
            }
            var grouped = store.db()
                    .queryForList(
                            """
                    SELECT p.lab_id FROM judging_run r JOIN submission_receipt p USING(receipt_id)
                    WHERE r.rejudge_batch_id=? AND p.lab_id IS NOT NULL GROUP BY p.lab_id
                    """,
                            String.class,
                            batch);
            for (String lab : grouped) {
                var affected = store.db()
                        .queryForList(
                                """
                        SELECT p.receipt_id FROM judging_run r JOIN submission_receipt p USING(receipt_id)
                        WHERE r.rejudge_batch_id=? AND p.lab_id=? ORDER BY p.receipt_id
                        """,
                                UUID.class,
                                batch,
                                lab);
                store.register(lab, batch, affected);
            }
            return batch;
        });
    }

    record Difference(
            UUID receiptId,
            UUID runId,
            int baseVersion,
            String oldVerdict,
            String newVerdict,
            java.math.BigDecimal oldScore,
            java.math.BigDecimal newScore,
            String labId) {}

    record Preview(UUID batchId, String state, String configId, String reason, List<Difference> differences) {}

    private Preview fetch(UUID batch) {
        var batches = store.db().queryForList("SELECT * FROM rejudge_batch WHERE batch_id=? FOR UPDATE", batch);
        if (batches.isEmpty()) throw Submission.missing();
        var b = batches.getFirst();
        var diff = store.db()
                .query(
                        """
                SELECT r.receipt_id,r.judging_run_id,r.base_version,old.technical_verdict,r.technical_verdict,
                    old.raw_score,r.raw_score,p.lab_id
                FROM judging_run r JOIN submission_receipt p USING(receipt_id)
                LEFT JOIN submission_result_version v ON v.receipt_id=r.receipt_id AND v.result_version_no=r.base_version
                JOIN judging_run old ON old.receipt_id=r.receipt_id AND (old.judging_run_id=v.judging_run_id
                    OR (r.base_version=0 AND old.run_no=1))
                WHERE r.rejudge_batch_id=? ORDER BY r.receipt_id FOR UPDATE OF p
                """,
                        (rs, i) -> new Difference(
                                rs.getObject(1, UUID.class),
                                rs.getObject(2, UUID.class),
                                rs.getInt(3),
                                rs.getString(4),
                                rs.getString(5),
                                rs.getBigDecimal(6),
                                rs.getBigDecimal(7),
                                rs.getString(8)),
                        batch);
        return new Preview(
                batch,
                (String) b.get("state"),
                (String) b.get("target_config_id"),
                (String) b.get("change_reason"),
                diff);
    }

    Preview preview(UUID batch) {
        return store.tx().execute(status -> {
            var view = fetch(batch);
            if (view.state().equals("RUNNING") && view.differences().stream().allMatch(d -> d.newVerdict() != null)) {
                store.db()
                        .update(
                                "UPDATE rejudge_batch SET state='PREVIEW',previewed_at=clock_timestamp() WHERE batch_id=?",
                                batch);
                return fetch(batch);
            }
            return view;
        });
    }

    String tag(Preview view) {
        return "\"" + store.fingerprint(view) + "\"";
    }

    void decide(UUID admin, UUID batch, boolean apply) {
        decide(admin, batch, apply, null, null, null);
    }

    void decide(UUID admin, UUID batch, boolean apply, String key, String expected, String reason) {
        store.tx().executeWithoutResult(status -> {
            var preview = fetch(batch);
            var state = apply ? "APPLIED" : "CANCELED";
            if (key != null) {
                var fingerprint = store.fingerprint(List.of(batch, apply, expected, reason));
                var saved = store.db()
                        .update(
                                """
                        INSERT INTO rejudge_decision(actor_id,request_key,batch_id,fingerprint,reason)
                        VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING
                        """,
                                admin,
                                key,
                                batch,
                                fingerprint,
                                reason);
                if (saved == 0) {
                    if (Boolean.TRUE.equals(store.db()
                            .queryForObject(
                                    """
                            SELECT EXISTS(SELECT FROM rejudge_decision
                            WHERE actor_id=? AND request_key=? AND fingerprint=?)
                            """,
                                    Boolean.class,
                                    admin,
                                    key,
                                    fingerprint))) return;
                    throw new Submission.Failure(409, "DECISION_CONFLICT");
                }
                if (!tag(preview).equals(expected)) throw new Submission.Failure(412, "VERSION_CONFLICT");
            }
            if (state.equals(preview.state())) return;
            if (!"PREVIEW".equals(preview.state()) && (apply || !"RUNNING".equals(preview.state())))
                throw new Submission.Failure(409, "NOT_READY");
            if (apply) apply(admin, preview);
            else
                store.db()
                        .update(
                                "UPDATE lab_score_operation SET state='CANCELED_FINAL' WHERE operation_id=? AND state='REGISTERING'",
                                batch);
            store.db()
                    .update(
                            """
                    UPDATE rejudge_batch SET state=?,decided_by=?,decided_at=clock_timestamp() WHERE batch_id=?
                    """,
                            state,
                            admin,
                            batch);
        });
    }

    private List<UUID> affected(String source) {
        // Include pending first runs: a partial correction must never silently skip them.
        return store.db()
                .queryForList(
                        """
                SELECT p.receipt_id FROM submission_receipt p
                LEFT JOIN submission_result_version v ON v.receipt_id=p.receipt_id AND v.superseded_at IS NULL
                JOIN judging_run r ON r.receipt_id=p.receipt_id AND (r.judging_run_id=v.judging_run_id
                    OR (v.judging_run_id IS NULL AND r.run_no=1))
                WHERE r.config_id=? ORDER BY p.receipt_id
                """,
                        UUID.class,
                        source);
    }

    private record Prior(UUID id, String ids, String fingerprint) {}

    private void apply(UUID actor, Preview preview) {
        var changes = preview.differences();
        String source = store.db()
                .queryForObject(
                        "SELECT source_config_id FROM rejudge_batch WHERE batch_id=?", String.class, preview.batchId());
        if (source != null) {
            // Serialize the final check with new receipts or a rejudge entering this configuration.
            store.db()
                    .queryForList(
                            "SELECT config_id FROM judging_config_version WHERE config_id IN (?,?) ORDER BY config_id FOR UPDATE",
                            source,
                            preview.configId());
            if (!affected(source)
                    .equals(changes.stream().map(Difference::receiptId).toList()))
                throw new Submission.Failure(409, "STALE_PREVIEW");
        } else {
            store.db()
                    .queryForList(
                            "SELECT config_id FROM judging_config_version WHERE config_id=? FOR KEY SHARE",
                            preview.configId());
        }
        for (var d : changes) {
            if (d.newScore() == null
                    || !Boolean.TRUE.equals(store.db()
                            .queryForObject(
                                    """
                    SELECT coalesce((SELECT result_version_no FROM submission_result_version WHERE receipt_id=? AND superseded_at IS NULL),0)=?
                    """,
                                    Boolean.class,
                                    d.receiptId(),
                                    d.baseVersion()))) throw new Submission.Failure(409, "STALE_PREVIEW");
        }
        var seqs = new java.util.HashMap<String, Long>();
        for (String lab : changes.stream()
                .map(Difference::labId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .sorted()
                .toList()) {
            var prior = store.db()
                    .query(
                            """
                    SELECT DISTINCT o.operation_id,o.affected_receipt_ids::text,o.fingerprint
                    FROM judging_run r JOIN submission_result_version v ON v.receipt_id=r.receipt_id
                        AND v.result_version_no=r.base_version
                    JOIN lab_score_operation o ON o.operation_id=v.operation_id AND o.lab_id=?
                    WHERE r.rejudge_batch_id=? AND o.state='APPLIED'
                    """,
                            (rs, i) -> new Prior(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)),
                            lab,
                            preview.batchId());
            for (var op : prior)
                peers.requireResolved(lab, op.id(), List.of(store.read(op.ids(), UUID[].class)), op.fingerprint());
            var affected = changes.stream()
                    .filter(d -> lab.equals(d.labId()))
                    .map(Difference::receiptId)
                    .toList();
            peers.pending(lab, preview.batchId(), affected, store.fingerprint(affected));
            Long seq = store.nextSource(lab);
            seqs.put(lab, seq);
            store.transition(lab, preview.batchId(), "APPLIED", seq);
            var anchor = changes.stream()
                    .filter(d -> lab.equals(d.labId()))
                    .findFirst()
                    .orElseThrow();
            store.event("LabGradeSourceChanged", preview.batchId(), anchor.receiptId(), anchor.runId(), null, seq);
        }
        for (var d : changes) {
            if (d.baseVersion() == 0 && d.labId() != null) {
                store.db()
                        .update(
                                """
                        UPDATE lab_score_operation o SET state='CANCELED_FINAL'
                        FROM submission_request q WHERE q.receipt_id=? AND o.operation_id=q.operation_id
                            AND o.lab_id=? AND o.state='PENDING'
                        """,
                                d.receiptId(),
                                d.labId());
            }
            results.activate(
                    d.receiptId(),
                    d.runId(),
                    preview.batchId(),
                    d.baseVersion(),
                    actor.toString(),
                    preview.reason(),
                    seqs.get(d.labId()));
        }
    }
}
