package com.codechallenge.submission.submission_service.submission;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

@Service
class History {
    private final SubmissionStore store;

    History(SubmissionStore store) {
        this.store = store;
    }

    record Filter(
            String problemId,
            String language,
            String verdict,
            String status,
            String labId,
            Instant from,
            Instant until) {}

    record Item(
            UUID receiptId,
            long receiptOrder,
            Instant receivedAt,
            String problemId,
            String problemVersionId,
            String language,
            String labId,
            String labItemId,
            boolean eligibleForGrade,
            UUID judgingRunId,
            Integer resultVersion,
            String status,
            String verdict,
            BigDecimal rawScore) {}

    record Page(List<Item> items, String nextCursor) {}

    record Detail(Item submission, String sourceCode, Long cpuMs, Long wallMs, Long peakBytes, String diagnostic) {
        @Override
        public String toString() {
            return "Detail[redacted]";
        }
    }

    private static final String SELECT =
            """
            SELECT p.receipt_id,p.receipt_seq,p.received_at,p.problem_id,p.problem_version_id,s.language,
                p.lab_id,p.lab_item_id,p.eligible_for_grade,r.judging_run_id,v.result_version_no,
                CASE WHEN r.state='FINISHED' THEN 'COMPLETED' ELSE r.state END,r.technical_verdict,r.raw_score
            """;
    private static final String FROM =
            """
             FROM submission_receipt p JOIN code_snapshot s USING(code_snapshot_id)
             LEFT JOIN submission_result_version v ON p.receipt_id=v.receipt_id AND
            """;
    private static final String CURRENT =
            """
             v.superseded_at IS NULL JOIN judging_run r ON r.receipt_id=p.receipt_id
               AND (v.judging_run_id=r.judging_run_id OR (v.judging_run_id IS NULL AND r.run_no=1))
            """;
    private static final RowMapper<Item> ITEM = (rs, i) -> new Item(
            rs.getObject(1, UUID.class),
            rs.getLong(2),
            rs.getTimestamp(3).toInstant(),
            rs.getString(4),
            rs.getString(5),
            rs.getString(6),
            rs.getString(7),
            rs.getString(8),
            rs.getBoolean(9),
            rs.getObject(10, UUID.class),
            rs.getObject(11, Integer.class),
            rs.getString(12),
            rs.getString(13),
            rs.getBigDecimal(14));

    Detail detail(UUID owner, UUID id, Integer version) {
        var args = new ArrayList<Object>();
        String join = CURRENT;
        if (version != null) {
            join = " v.result_version_no=? JOIN judging_run r ON r.judging_run_id=v.judging_run_id ";
            args.add(version);
        }
        args.add(owner);
        args.add(id);
        var rows = store.db()
                .query(
                        SELECT + ",s.code_payload,a.cpu_ms,a.wall_ms,a.peak_bytes,a.public_diagnostic "
                                + FROM + join
                                + """
                 LEFT JOIN judging_attempt a ON r.selected_attempt_id=a.attempt_id
                 WHERE p.user_id=? AND p.receipt_id=?
                """,
                        (rs, i) -> new Detail(
                                ITEM.mapRow(rs, i),
                                rs.getString(15),
                                rs.getObject(16, Long.class),
                                rs.getObject(17, Long.class),
                                rs.getObject(18, Long.class),
                                "COMPILATION_FAILED".equals(rs.getString(19)) ? "COMPILATION_FAILED" : null),
                        args.toArray());
        if (rows.isEmpty()) throw Submission.missing();
        return rows.getFirst();
    }

    Page list(UUID owner, Filter filter, int limit, UUID cursor) {
        if (limit < 1
                || limit > 100
                || filter.from() != null
                        && filter.until() != null
                        && filter.from().isAfter(filter.until())) throw new Submission.Failure(400, "INVALID_QUERY");
        var where = new StringBuilder(" WHERE p.user_id=? ");
        var args = new ArrayList<Object>();
        args.add(owner);
        add(where, args, "p.problem_id=?", filter.problemId());
        add(where, args, "s.language=?", filter.language());
        add(where, args, "r.technical_verdict=?", filter.verdict());
        if (filter.status() != null
                && !java.util.Set.of("QUEUED", "RUNNING", "COMPLETED", "SYSTEM_ERROR")
                        .contains(filter.status())) throw new Submission.Failure(400, "INVALID_QUERY");
        add(where, args, "r.state=?", "COMPLETED".equals(filter.status()) ? "FINISHED" : filter.status());
        add(where, args, "p.lab_id=?", filter.labId());
        add(where, args, "p.received_at>=?", filter.from() == null ? null : java.sql.Timestamp.from(filter.from()));
        add(where, args, "p.received_at<?", filter.until() == null ? null : java.sql.Timestamp.from(filter.until()));
        if (cursor != null) {
            var anchors = store.db()
                    .queryForList(
                            """
                    SELECT received_at,receipt_seq FROM submission_cursor
                    WHERE cursor_id=? AND user_id=? AND filter_hash=? AND expires_at>clock_timestamp()
                    """,
                            cursor,
                            owner,
                            store.fingerprint(filter));
            if (anchors.isEmpty()) throw new Submission.Failure(400, "INVALID_CURSOR");
            where.append(" AND (p.received_at,p.receipt_seq)<(?,?)");
            args.add(anchors.getFirst().get("received_at"));
            args.add(anchors.getFirst().get("receipt_seq"));
        }
        args.add(limit + 1);
        var items = store.db()
                .query(
                        SELECT + FROM + CURRENT + where + " ORDER BY p.received_at DESC,p.receipt_seq DESC LIMIT ?",
                        ITEM,
                        args.toArray());
        if (items.size() <= limit) return new Page(items, null);
        var last = items.get(limit - 1);
        UUID next = UUID.randomUUID();
        store.db().update("DELETE FROM submission_cursor WHERE expires_at<=clock_timestamp()");
        store.db()
                .update(
                        "INSERT INTO submission_cursor(cursor_id,user_id,filter_hash,received_at,receipt_seq) VALUES (?,?,?,?,?)",
                        next,
                        owner,
                        store.fingerprint(filter),
                        java.sql.Timestamp.from(last.receivedAt()),
                        last.receiptOrder());
        return new Page(items.subList(0, limit), next.toString());
    }

    private void add(StringBuilder where, List<Object> args, String predicate, Object value) {
        if (value != null) {
            where.append(" AND ").append(predicate);
            args.add(value);
        }
    }
}
