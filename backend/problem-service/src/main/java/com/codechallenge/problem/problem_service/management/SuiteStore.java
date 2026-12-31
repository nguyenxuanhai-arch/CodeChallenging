package com.codechallenge.problem.problem_service.management;

import static com.codechallenge.problem.problem_service.management.ManagementError.conflict;
import static com.codechallenge.problem.problem_service.management.ManagementError.require;
import static com.codechallenge.problem.problem_service.management.ManagementInput.JSON;
import static com.codechallenge.problem.problem_service.management.ManagementInput.id;
import static com.codechallenge.problem.problem_service.management.ManagementInput.parse;
import static com.codechallenge.problem.problem_service.management.ManagementInput.suite;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class SuiteStore {
    private final JdbcTemplate db;

    SuiteStore(JdbcTemplate db) {
        this.db = db;
    }

    record Metadata(
            String problemId,
            String problemVersionId,
            String testSuiteVersionId,
            String comparatorVersionId,
            String gradingConfigId,
            String language,
            int timeLimitMs,
            int memoryLimitMiB,
            int testCount,
            java.util.List<String> testCaseIds,
            java.util.List<String> mandatoryTestCaseIds) {}

    Metadata metadata(String version, String language, String suite, boolean fresh) {
        // A sealed suite binds one immutable version of the problem and comparator.
        var rows = db.query(
                """
                SELECT v.problem_id, s.test_suite_version_id, s.comparator_version_id,
                       v.time_limit_ms, v.memory_limit_mib, count(*) AS tests, array_agg(t.test_case_id::text ORDER BY t.ordinal) AS ids,
                       array_agg(t.test_case_id::text ORDER BY t.ordinal) FILTER (WHERE t.mandatory) AS mandatory_ids
                FROM problem_version v JOIN problem p ON p.problem_id=v.problem_id
                JOIN version_control c ON c.problem_version_id=v.problem_version_id
                JOIN test_suite_version s ON s.problem_version_id=v.problem_version_id
                JOIN test_case t ON t.test_suite_version_id=s.test_suite_version_id
                WHERE v.problem_version_id=? AND ?=ANY(v.languages)
                  AND s.test_suite_version_id=coalesce(?,c.active_suite)
                  AND s.state='PUBLISHED' AND s.verification_ref IS NOT NULL AND v.published_at IS NOT NULL
                  AND s.comparator_version_id=c.comparator_version_id AND s.content_revision=c.content_revision
                  AND (NOT ? OR (p.state='PUBLISHED' AND p.visibility='PUBLIC' AND c.state='PUBLISHED'
                       AND p.current_version_id=v.problem_version_id AND s.test_suite_version_id=c.active_suite))
                GROUP BY v.problem_id,s.test_suite_version_id,s.comparator_version_id,v.time_limit_ms,v.memory_limit_mib
                HAVING bool_or(t.mandatory)
                """,
                (r, i) -> {
                    String suiteId = r.getString("test_suite_version_id");
                    String grading = UUID.nameUUIDFromBytes(
                                    ("grading:" + suiteId).getBytes(java.nio.charset.StandardCharsets.UTF_8))
                            .toString();
                    return new Metadata(
                            r.getString("problem_id"),
                            version,
                            suiteId,
                            r.getString("comparator_version_id"),
                            grading,
                            language,
                            r.getInt("time_limit_ms"),
                            r.getInt("memory_limit_mib"),
                            r.getInt("tests"),
                            java.util.List.of((String[]) r.getArray("ids").getArray()),
                            java.util.List.of(
                                    (String[]) r.getArray("mandatory_ids").getArray()));
                },
                version,
                language,
                suite,
                fresh);
        if (rows.isEmpty()) throw ManagementError.missing();
        return rows.getFirst();
    }

    record Suite(String id, String problem, String version, int number, String state, long revision, UUID comparator) {}

    Suite get(String id) {
        return db
                .query(
                        """
            SELECT s.*,v.problem_id FROM test_suite_version s JOIN version_control v USING(problem_version_id)
            WHERE test_suite_version_id=?
            """,
                        (r, n) -> new Suite(
                                id,
                                r.getString("problem_id"),
                                r.getString("problem_version_id"),
                                r.getInt("suite_no"),
                                r.getString("state"),
                                r.getLong("content_revision"),
                                r.getObject("comparator_version_id", UUID.class)),
                        id)
                .stream()
                .findFirst()
                .orElseThrow(ManagementError::missing);
    }

    JsonNode list(String v) {
        return JSON.valueToTree(db.queryForList(
                """
            SELECT test_suite_version_id AS "testSuiteVersionId",suite_no AS "versionNo",state,
              content_revision AS "contentRevision" FROM test_suite_version WHERE problem_version_id=? ORDER BY suite_no DESC
            """,
                v));
    }

    JsonNode cases(String suite, boolean worker) {
        var cases = JSON.createArrayNode();
        db.query(
                """
            SELECT test_case_id,visibility,i.body AS input,o.body AS output,mandatory,group_key,weight
            FROM test_case JOIN test_content i ON i.content_id=input_ref JOIN test_content o ON o.content_id=expected_output_ref
            WHERE test_suite_version_id=? ORDER BY ordinal
            """,
                r -> {
                    var c = cases.addObject()
                            .put("visibility", r.getString("visibility"))
                            .put("input", r.getString("input"))
                            .put("expectedOutput", r.getString("output"))
                            .put("mandatory", r.getBoolean("mandatory"));
                    if (worker) c.put("testCaseId", r.getString("test_case_id"));
                    if (r.getString("group_key") != null) c.put("groupKey", r.getString("group_key"));
                    if (r.getString("weight") != null) c.put("weight", r.getString("weight"));
                },
                suite);
        return cases;
    }

    ObjectNode admin(Suite s) {
        return JSON.createObjectNode()
                .put("testSuiteVersionId", s.id())
                .put("problemVersionId", s.version())
                .put("versionNo", s.number())
                .put("state", s.state())
                .set("cases", cases(s.id(), false));
    }

    ObjectNode runner(Suite s) {
        var config = parse(db.queryForObject(
                """
            SELECT (options||jsonb_build_object('mode',mode,'versionNo',version_no,'comparatorKey',comparator_key,
                'implementationRef',implementation_ref))::text FROM comparator_version WHERE comparator_version_id=?
            """,
                String.class,
                s.comparator()));
        config.put("comparatorVersionId", s.comparator().toString());
        var result = JSON.createObjectNode().put("testSuiteVersionId", s.id()).put("problemVersionId", s.version());
        result.set("comparatorConfig", config);
        result.set("cases", cases(s.id(), true));
        return result;
    }

    String create(VersionStore.Version v, UUID actor, JsonNode body) {
        suite(body);
        var input = JSON.convertValue(body, ManagementInput.TestSuiteInput.class);
        conflict(v.state().equals("DRAFT") || v.state().equals("PUBLISHED"));
        String id = UUID.randomUUID().toString();
        db.update(
                """
            INSERT INTO test_suite_version(test_suite_version_id,problem_version_id,suite_no,content_revision,
              comparator_version_id,created_by,change_reason,state)
            SELECT ?,?,coalesce(max(suite_no),0)+1,?,?,?,?,'DRAFT' FROM test_suite_version WHERE problem_version_id=?
            """,
                id,
                v.problemVersionId(),
                v.contentRevision(),
                v.comparator(),
                actor,
                input.reason(),
                v.problemVersionId());
        int ordinal = 0;
        for (var c : input.cases()) {
            var in = UUID.randomUUID();
            var out = UUID.randomUUID();
            db.update("INSERT INTO test_content VALUES (?,?),(?,?)", in, c.input(), out, c.expectedOutput());
            db.update(
                    "INSERT INTO test_case VALUES (?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID(),
                    id,
                    ++ordinal,
                    c.visibility(),
                    in,
                    out,
                    c.mandatory(),
                    c.groupKey(),
                    c.weight());
        }
        return id;
    }

    ObjectNode verificationRequest(VersionStore.Version v, Suite s) {
        conflict(v.state().equals("DRAFT") || v.state().equals("PUBLISHED"));
        conflict(s.state().equals("DRAFT") && s.revision() == v.contentRevision());
        require(v.solution() != null, "REFERENCE_SOLUTION_REQUIRED");
        require(
                db.queryForObject(
                        """
            SELECT count(DISTINCT visibility)=2 AND bool_or(mandatory) FROM test_case WHERE test_suite_version_id=?
            """,
                        Boolean.class,
                        s.id()),
                "TEST_SUITE_INCOMPLETE");
        var request = runner(s).put("referenceSolutionRef", v.solution()).put("contentRevision", v.contentRevision());
        var limits = db.queryForMap(
                "SELECT time_limit_ms,memory_limit_mib FROM problem_version WHERE problem_version_id=?", s.version());
        request.put("timeLimitMs", (Integer) limits.get("time_limit_ms"));
        request.put("memoryLimitBytes", ((Integer) limits.get("memory_limit_mib")).longValue() * 1048576);
        request.set(
                "languages",
                parse(db.queryForObject(
                                "SELECT jsonb_build_object('items',languages)::text FROM problem_version WHERE problem_version_id=?",
                                String.class,
                                s.version()))
                        .get("items"));
        return request;
    }

    void verified(VersionStore.Version v, Suite s, JudgingClient.Verification receipt) {
        conflict(s.revision() == v.contentRevision() && s.comparator().equals(v.comparator()));
        conflict(db.update(
                        """
            UPDATE test_suite_version SET state='VERIFIED',sealed_at=now(),verification_ref=?
            WHERE test_suite_version_id=? AND state='DRAFT'
            """,
                        receipt.reference(),
                        s.id())
                == 1);
        db.update("INSERT INTO verification_evidence VALUES (?,?)", s.id(), receipt.runtime());
    }

    void checkLimits(AttemptLease lease) {
        if (!db.queryForObject(
                """
            SELECT EXISTS(SELECT FROM problem_version WHERE problem_version_id=? AND ?=ANY(languages)
               AND time_limit_ms=? AND memory_limit_mib::bigint*1048576=?)
            """,
                Boolean.class,
                lease.problemVersionId(),
                lease.language(),
                lease.timeLimitMs(),
                lease.memoryLimitBytes())) throw new ManagementError(409, "LEASE_STALE");
    }

    void activate(VersionStore.Version v, Suite s) {
        conflict(s.state().equals("VERIFIED") && s.revision() == v.contentRevision());
        if (v.state().equals("PUBLISHED")) {
            boolean identical = db.queryForObject(
                    """
                WITH samples AS (SELECT row_number() OVER (ORDER BY ordinal) AS pos,i.body AS x,o.body AS y
                  FROM test_case JOIN test_content i ON i.content_id=input_ref JOIN test_content o ON o.content_id=expected_output_ref
                  WHERE test_suite_version_id=? AND visibility='SAMPLE'),
                prior AS (SELECT row_number() OVER (ORDER BY ordinal) AS pos,input AS x,output AS y FROM public_example WHERE problem_version_id=?)
                SELECT NOT EXISTS(SELECT FROM samples FULL JOIN prior USING(pos,x,y) WHERE samples.pos IS NULL OR prior.pos IS NULL)
                """,
                    Boolean.class,
                    s.id(),
                    s.version());
            require(identical, "NEW_PROBLEM_VERSION_REQUIRED");
            db.update("UPDATE test_suite_version SET state='PUBLISHED' WHERE test_suite_version_id=?", s.id());
        } else conflict(v.state().equals("DRAFT"));
        db.update(
                "UPDATE version_control SET active_suite=?,revision=revision+1 WHERE problem_version_id=?",
                s.id(),
                s.version());
    }
}
