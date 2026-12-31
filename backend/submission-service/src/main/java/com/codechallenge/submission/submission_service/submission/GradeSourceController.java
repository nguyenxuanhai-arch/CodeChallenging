package com.codechallenge.submission.submission_service.submission;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/submission/labs/{labId}")
class GradeSourceController {
    private final SubmissionStore store;
    private final JwtDecoder decoder;

    GradeSourceController(SubmissionStore store, JwtDecoder decoder) {
        this.store = store;
        this.decoder = decoder;
    }

    record Applied(UUID receiptId, UUID judgingRunId, int resultVersion) {}

    record Operation(
            String labId,
            UUID operationId,
            String state,
            Long sourceSeq,
            List<UUID> affectedReceiptIds,
            List<Applied> appliedResults) {}

    record Row(
            UUID receiptId,
            long receiptOrder,
            UUID userId,
            String labItemId,
            Instant receivedAt,
            boolean eligibleForGrade,
            String deadlineVersionId,
            UUID judgingRunId,
            String configId,
            Integer resultVersion,
            UUID operationId,
            String status,
            String verdict,
            BigDecimal rawScore,
            BigDecimal numerator,
            Integer denominator) {}

    record Page(String labId, UUID snapshotId, long sourceSeq, List<Row> items, UUID nextCursor) {}

    @GetMapping("/grade-source-operations/{operationId}")
    Operation operation(
            @RequestHeader HttpHeaders headers, @PathVariable String labId, @PathVariable UUID operationId) {
        LearningIdentity.requireReader(headers, decoder);
        var rows = store.db()
                .queryForList(
                        """
                SELECT state,source_seq,affected_receipt_ids::text AS ids FROM lab_score_operation
                WHERE lab_id=? AND operation_id=?
                """,
                        labId,
                        operationId);
        if (rows.isEmpty()) throw Submission.missing();
        var row = rows.getFirst();
        String state = (String) row.get("state");
        var affected = List.of(store.read((String) row.get("ids"), UUID[].class));
        // Historical versions remain evidence even after a subsequent rejudge.
        List<Applied> results = List.of();
        if ("APPLIED".equals(state)) {
            results = store.db()
                    .query(
                            """
                    SELECT v.receipt_id,v.judging_run_id,v.result_version_no
                    FROM submission_result_version v JOIN submission_receipt p USING(receipt_id)
                    WHERE p.lab_id=? AND v.operation_id=? ORDER BY p.receipt_seq
                    """,
                            (rs, i) ->
                                    new Applied(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3)),
                            labId,
                            operationId);
            if (results.isEmpty()
                    || results.size() != affected.size()
                    || !new java.util.HashSet<>(affected)
                            .equals(results.stream()
                                    .map(Applied::receiptId)
                                    .collect(java.util.stream.Collectors.toSet()))) throw Submission.unavailable();
        }
        return new Operation(labId, operationId, state, (Long) row.get("source_seq"), affected, results);
    }

    @GetMapping("/grade-source")
    Page source(
            @RequestHeader HttpHeaders headers,
            @PathVariable String labId,
            @RequestParam(required = false) UUID snapshotId,
            @RequestParam(required = false) UUID cursor,
            @RequestParam(defaultValue = "20") int limit) {
        LearningIdentity.requireReader(headers, decoder);
        if (limit < 1 || limit > 100 || cursor != null && snapshotId == null)
            throw new Submission.Failure(400, "INVALID_QUERY");
        return store.tx().execute(status -> {
            UUID id = snapshotId == null ? freeze(labId) : snapshotId;
            var revisions = store.db()
                    .queryForList(
                            """
                    SELECT source_seq FROM grade_snapshot WHERE lab_id=? AND snapshot_id=?
                        AND expires_at>clock_timestamp() FOR SHARE
                    """,
                            Long.class,
                            labId,
                            id);
            if (revisions.isEmpty()) throw Submission.missing();
            long after = 0;
            if (cursor != null) {
                var anchor = store.db()
                        .queryForList(
                                """
                        SELECT receipt_seq FROM grade_snapshot_row WHERE snapshot_id=? AND cursor_id=?
                        """,
                                Long.class,
                                id,
                                cursor);
                if (anchor.isEmpty()) throw new Submission.Failure(400, "INVALID_CURSOR");
                after = anchor.getFirst();
            }
            var rows = store.db()
                    .query(
                            """
                    SELECT receipt_id,receipt_seq,user_id,lab_item_id,received_at,eligible,deadline_version_id,
                           judging_run_id,config_id,result_version,operation_id,state,verdict,raw_score,numerator,denominator
                    FROM grade_snapshot_row WHERE snapshot_id=? AND receipt_seq>? ORDER BY receipt_seq LIMIT ?
                    """,
                            (rs, i) -> new Row(
                                    rs.getObject(1, UUID.class),
                                    rs.getLong(2),
                                    rs.getObject(3, UUID.class),
                                    rs.getString(4),
                                    rs.getTimestamp(5).toInstant(),
                                    rs.getBoolean(6),
                                    rs.getString(7),
                                    rs.getObject(8, UUID.class),
                                    rs.getString(9),
                                    rs.getObject(10, Integer.class),
                                    rs.getObject(11, UUID.class),
                                    rs.getString(12),
                                    rs.getString(13),
                                    rs.getBigDecimal(14),
                                    rs.getBigDecimal(15),
                                    rs.getObject(16, Integer.class)),
                            id,
                            after,
                            limit + 1);
            if (rows.size() <= limit) return new Page(labId, id, revisions.getFirst(), rows, null);
            UUID next = store.db()
                    .queryForObject(
                            "SELECT cursor_id FROM grade_snapshot_row WHERE snapshot_id=? AND receipt_id=?",
                            UUID.class,
                            id,
                            rows.get(limit - 1).receiptId());
            return new Page(labId, id, revisions.getFirst(), rows.subList(0, limit), next);
        });
    }

    private UUID freeze(String lab) {
        // Serialize snapshot creation with receipt/result commits for this Lab only.
        var seq =
                store.db().queryForList("SELECT source_seq FROM lab_source WHERE lab_id=? FOR UPDATE", Long.class, lab);
        if (seq.isEmpty()) throw Submission.missing();
        store.db().update("DELETE FROM grade_snapshot WHERE lab_id=? AND expires_at<=clock_timestamp()", lab);
        var existing = store.db()
                .queryForList(
                        "SELECT snapshot_id FROM grade_snapshot WHERE lab_id=? AND source_seq=?",
                        UUID.class,
                        lab,
                        seq.getFirst());
        if (!existing.isEmpty()) return existing.getFirst();
        UUID id = UUID.randomUUID();
        store.db()
                .update(
                        "INSERT INTO grade_snapshot VALUES (?,?,?,clock_timestamp()+interval '15 minutes')",
                        id,
                        lab,
                        seq.getFirst());
        store.db()
                .update(
                        """
                INSERT INTO grade_snapshot_row(snapshot_id,receipt_seq,receipt_id,user_id,lab_item_id,received_at,eligible,
                        deadline_version_id,judging_run_id,config_id,result_version,operation_id,state,verdict,
                        raw_score,numerator,denominator)
                SELECT ?,g.receipt_seq,g.receipt_id,g.user_id,g.lab_item_id,g.received_at,g.eligible_for_grade,
                    g.deadline_version_id,g.judging_run_id,r.config_id,g.result_version_no,v.operation_id,
                    CASE g.state WHEN 'FINISHED' THEN 'COMPLETED' ELSE g.state END,
                    g.technical_verdict,g.raw_score,CASE WHEN g.raw_score IS NOT NULL THEN g.numerator END,g.denominator
                FROM grade_source g JOIN judging_run r USING(judging_run_id)
                LEFT JOIN submission_result_version v ON v.judging_run_id=g.judging_run_id
                WHERE g.lab_id=?
                """,
                        id,
                        lab);
        return id;
    }
}
