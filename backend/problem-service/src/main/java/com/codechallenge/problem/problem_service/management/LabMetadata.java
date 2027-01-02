package com.codechallenge.problem.problem_service.management;

import com.codechallenge.problem.problem_service.catalog.LabAccess;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LabMetadata {
    private final JdbcTemplate db;
    private final SuiteStore suites;
    private final LabAccess access;
    private final ObjectMapper json;

    LabMetadata(JdbcTemplate db, SuiteStore suites, LabAccess access, ObjectMapper json) {
        this.db = db;
        this.suites = suites;
        this.access = access;
        this.json = json;
    }

    @org.springframework.web.bind.annotation.ExceptionHandler({
        ManagementError.class,
        com.codechallenge.problem.problem_service.catalog.CatalogError.class,
        org.springframework.dao.DataAccessException.class
    })
    ResponseEntity<?> error(Exception failure) {
        int status = failure instanceof ManagementError m
                ? m.status
                : failure instanceof com.codechallenge.problem.problem_service.catalog.CatalogError c ? c.status : 503;
        String code = failure instanceof org.springframework.dao.DataAccessException
                ? "DEPENDENCY_UNAVAILABLE"
                : failure.getMessage();
        var problem = org.springframework.http.ProblemDetail.forStatus(status);
        problem.setProperty("code", code);
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .body(problem);
    }

    @GetMapping("/internal/v1/problem/problem-versions/{version}/lab-metadata")
    @Transactional(readOnly = true)
    ResponseEntity<JsonNode> metadata(@RequestHeader HttpHeaders headers, @PathVariable String version) {
        var user = access.instructor(headers);
        var rows = db.queryForList(
                """
                SELECT v.*,c.active_suite FROM problem_version v JOIN problem p USING(problem_id)
                JOIN version_control c USING(problem_version_id)
                WHERE v.problem_version_id=? AND v.published_at IS NOT NULL AND c.state='PUBLISHED'
                  AND ((p.state='PUBLISHED' AND p.visibility='PUBLIC') OR EXISTS
                    (SELECT 1 FROM problem_editor e WHERE e.problem_id=p.problem_id AND e.user_id=?))
                """,
                version,
                user);
        if (rows.isEmpty()) throw ManagementError.missing();
        var row = rows.getFirst();
        var langs = db.queryForList(
                "SELECT unnest(languages) FROM problem_version WHERE problem_version_id=?", String.class, version);
        if (langs.isEmpty()) throw ManagementError.missing();
        var m = suites.metadata(version, langs.getFirst(), null, false);
        var result = json.createObjectNode()
                .put("problemId", m.problemId())
                .put("problemVersionId", version)
                .put("title", row.get("title").toString())
                .put("testSuiteVersionId", m.testSuiteVersionId())
                .put("gradingConfigId", m.gradingConfigId());
        result.set("languages", json.valueToTree(langs));
        result.set("testCaseIds", json.valueToTree(m.testCaseIds()));
        var groups = result.putObject("groups");
        boolean complete = true;
        for (var test : db.queryForList(
                "SELECT test_case_id,group_key FROM test_case WHERE test_suite_version_id=? ORDER BY ordinal",
                m.testSuiteVersionId())) {
            Object key = test.get("group_key");
            if (key == null) complete = false;
            else {
                String group = key.toString();
                if (!groups.has(group)) groups.putArray(group);
                ((com.fasterxml.jackson.databind.node.ArrayNode) groups.get(group))
                        .add(test.get("test_case_id").toString());
            }
        }
        var modes = result.putArray("eligibleModes").add("ALL_OR_NOTHING").add("PARTIAL");
        if (complete && !groups.isEmpty()) modes.add("SUBTASK");
        var keys = result.putArray("groupKeys");
        groups.fieldNames().forEachRemaining(keys::add);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
