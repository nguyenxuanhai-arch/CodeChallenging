package com.codechallenge.problem.problem_service.catalog;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class CatalogRepository {
    private static final String SUMMARY =
            """
            SELECT p.problem_id, v.problem_version_id, v.title, v.difficulty,
              ARRAY(SELECT topic_id::text FROM problem_version_topic WHERE problem_version_id=v.problem_version_id ORDER BY topic_id) topics,
              ARRAY(SELECT tag_id::text FROM problem_version_tag WHERE problem_version_id=v.problem_version_id ORDER BY tag_id) tags
            """;
    private static final String PUBLIC =
            """
            FROM problem p JOIN problem_version v ON v.problem_id=p.problem_id
            WHERE p.state='PUBLISHED' AND p.visibility='PUBLIC'
              AND p.current_version_id=v.problem_version_id AND v.published_at IS NOT NULL
            """;
    private final NamedParameterJdbcTemplate jdbc;

    CatalogRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static List<String> strings(ResultSet rs, String name) throws SQLException {
        return List.of((String[]) rs.getArray(name).getArray());
    }

    private static CatalogQuery.Summary summary(ResultSet rs) throws SQLException {
        return new CatalogQuery.Summary(
                rs.getString("problem_id"),
                rs.getString("problem_version_id"),
                rs.getString("title"),
                rs.getString("difficulty"),
                strings(rs, "topics"),
                strings(rs, "tags"));
    }

    List<CatalogQuery.Row> list(CatalogQuery query, CatalogQuery.Key after, CatalogQuery.Progress progress) {
        String sort =
                switch (query.sort()) {
                    case "TITLE_ASC" -> "v.title COLLATE catalog_vi";
                    case "DIFFICULTY_ASC" -> "CASE v.difficulty WHEN 'EASY' THEN '1' WHEN 'MEDIUM' THEN '2' ELSE '3' END";
                    default -> "v.published_at";
                };
        boolean desc = query.sort().equals("UPDATED_DESC");
        var sql = new StringBuilder(SUMMARY)
                .append(", (")
                .append(sort)
                .append(")::text AS sort_key ")
                .append(PUBLIC);
        var args = new MapSqlParameterSource("size", query.limit() + 1);
        if (query.difficulty() != null) {
            sql.append(" AND v.difficulty=:difficulty");
            args.addValue("difficulty", query.difficulty());
        }
        if (query.topicId() != null) {
            sql.append(
                    " AND EXISTS (SELECT FROM problem_version_topic t WHERE t.problem_version_id=v.problem_version_id AND t.topic_id=:topic)");
            args.addValue("topic", query.topicId());
        }
        if (query.tagId() != null) {
            sql.append(
                    " AND EXISTS (SELECT FROM problem_version_tag t WHERE t.problem_version_id=v.problem_version_id AND t.tag_id=:tag)");
            args.addValue("tag", query.tagId());
        }
        if (query.q() != null) {
            sql.append(
                    """
                     AND catalog_fold(:q) <> '' AND (strpos(catalog_fold(v.title),catalog_fold(:q))>0
                     OR EXISTS (SELECT FROM problem_version_topic x JOIN topic t USING(topic_id)
                        WHERE x.problem_version_id=v.problem_version_id AND strpos(catalog_fold(t.name),catalog_fold(:q))>0)
                     OR EXISTS (SELECT FROM problem_version_tag x JOIN tag t USING(tag_id)
                        WHERE x.problem_version_id=v.problem_version_id AND strpos(catalog_fold(t.name),catalog_fold(:q))>0))
                    """);
            args.addValue("q", query.q());
        }
        if (progress != null) {
            var ids = new java.util.HashSet<>(progress.solved());
            if ("ATTEMPTED".equals(query.myStatus())) {
                ids.clear();
                ids.addAll(progress.attempted());
                ids.removeAll(progress.solved());
            }
            boolean exclude = "NOT_STARTED".equals(query.myStatus());
            if (exclude) ids.addAll(progress.attempted());
            if (!ids.isEmpty()) {
                sql.append(exclude ? " AND p.problem_id NOT IN (:ids)" : " AND p.problem_id IN (:ids)");
                args.addValue("ids", ids);
            } else if (!exclude) return List.of();
        }
        if (after != null) {
            String value = desc ? "CAST(:last AS timestamptz)" : ":last";
            sql.append(" AND ((")
                    .append(sort)
                    .append(desc ? ") < " : ") > ")
                    .append(value)
                    .append(" OR ((")
                    .append(sort)
                    .append(") = ")
                    .append(value)
                    .append(" AND p.problem_id > :id))");
            args.addValue("last", after.value()).addValue("id", after.id());
        }
        sql.append(" ORDER BY ").append(sort).append(desc ? " DESC" : " ASC").append(", p.problem_id ASC LIMIT :size");
        return jdbc.query(
                sql.toString(),
                args,
                (rs, n) -> new CatalogQuery.Row(
                        summary(rs), new CatalogQuery.Key(rs.getString("sort_key"), rs.getString("problem_id"))));
    }

    private static com.fasterxml.jackson.databind.JsonNode comparison(String value) throws SQLException {
        if (value == null) return null;
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(value);
        } catch (java.io.IOException e) {
            throw new SQLException("Invalid comparison metadata");
        }
    }

    Optional<CatalogQuery.Detail> detail(String problem, String version, boolean granted) {
        var args = new MapSqlParameterSource("problem", problem).addValue("version", version);
        String source = granted
                ? """
                FROM problem p JOIN problem_version v ON p.problem_id=v.problem_id
                WHERE v.published_at IS NOT NULL AND p.state <> 'DRAFT'
                """
                : PUBLIC;
        String sql = SUMMARY
                + """
                , v.statement,v.input_spec,v.output_spec,v.constraints_text,v.languages,v.time_limit_ms,v.memory_limit_mib,
                (SELECT jsonb_strip_nulls(jsonb_build_object('mode',m.mode,
                  'comparatorTolerance',m.options->'comparatorTolerance',
                  'numericTokenPositions',m.options->'numericTokenPositions'))::text FROM version_control vc
                   JOIN comparator_version m USING(comparator_version_id)
                   WHERE vc.problem_version_id=v.problem_version_id AND vc.active_suite IS NOT NULL) AS comparison
                """
                + source + " AND p.problem_id=:problem AND v.problem_version_id=:version";
        return jdbc
                .query(
                        sql,
                        args,
                        (rs, n) -> new CatalogQuery.Detail(
                                summary(rs),
                                rs.getString("statement"),
                                rs.getString("input_spec"),
                                rs.getString("output_spec"),
                                rs.getString("constraints_text"),
                                strings(rs, "languages"),
                                new CatalogQuery.Limits(rs.getInt("time_limit_ms"), rs.getInt("memory_limit_mib")),
                                comparison(rs.getString("comparison")),
                                jdbc.query(
                                        "SELECT input,output FROM public_example WHERE problem_version_id=:version ORDER BY ordinal",
                                        args,
                                        (row, index) -> new CatalogQuery.Example(row.getString(1), row.getString(2)))))
                .stream()
                .findFirst();
    }
}
