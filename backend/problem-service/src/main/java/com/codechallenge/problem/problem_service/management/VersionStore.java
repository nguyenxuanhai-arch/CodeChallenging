package com.codechallenge.problem.problem_service.management;

import static com.codechallenge.problem.problem_service.management.ManagementError.conflict;
import static com.codechallenge.problem.problem_service.management.ManagementError.require;
import static com.codechallenge.problem.problem_service.management.ManagementInput.JSON;
import static com.codechallenge.problem.problem_service.management.ManagementInput.MIB;
import static com.codechallenge.problem.problem_service.management.ManagementInput.draft;
import static com.codechallenge.problem.problem_service.management.ManagementInput.parse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class VersionStore {
    private final JdbcTemplate db;

    VersionStore(JdbcTemplate db) {
        this.db = db;
    }

    record Version(
            String problemId,
            String problemVersionId,
            int versionNo,
            String state,
            String testSuiteVersionId,
            long revision,
            long contentRevision,
            UUID comparator,
            String solution) {
        String tag() {
            return "\"" + problemVersionId + "-" + revision + "\"";
        }

        ObjectNode view() {
            var v = JSON.createObjectNode()
                    .put("problemId", problemId)
                    .put("problemVersionId", problemVersionId)
                    .put("versionNo", versionNo)
                    .put("state", state);
            if (testSuiteVersionId != null) v.put("testSuiteVersionId", testSuiteVersionId);
            return v;
        }
    }

    Version get(String p, String v) {
        return db
                .query(
                        """
          SELECT c.*,v.version_no FROM version_control c JOIN problem_version v USING(problem_version_id)
          WHERE c.problem_id=? AND c.problem_version_id=?
          """,
                        (r, n) -> new Version(
                                p,
                                v,
                                r.getInt("version_no"),
                                r.getString("state"),
                                r.getString("active_suite"),
                                r.getLong("revision"),
                                r.getLong("content_revision"),
                                r.getObject("comparator_version_id", UUID.class),
                                r.getString("reference_solution_ref")),
                        p,
                        v)
                .stream()
                .findFirst()
                .orElseThrow(ManagementError::missing);
    }

    JsonNode list(UUID actor, String problem) {
        if (problem == null)
            return JSON.valueToTree(db.queryForList(
                    """
            SELECT p.problem_id AS "problemId", p.slug,p.state,p.current_version_id AS "currentVersionId"
            FROM problem p JOIN problem_editor e USING(problem_id) WHERE e.user_id=? ORDER BY p.problem_id
            """,
                    actor));
        return JSON.valueToTree(db.queryForList(
                """
            SELECT c.problem_id AS "problemId",c.problem_version_id AS "problemVersionId",v.version_no AS "versionNo",c.state
            FROM version_control c JOIN problem_version v USING(problem_version_id) WHERE c.problem_id=? ORDER BY v.version_no DESC
            """,
                problem));
    }

    ObjectNode content(String v) {
        return parse(db.queryForObject(
                """
           SELECT (jsonb_strip_nulls(jsonb_build_object('title',title,'statement',statement,'difficulty',difficulty,
             'inputSpec',input_spec,'outputSpec',output_spec,'constraints',constraints_text,'languages',languages,
             'timeLimitMs',time_limit_ms,'memoryLimitBytes',memory_limit_mib::bigint*1048576,
             'reason',change_reason,'referenceSolutionRef',reference_solution_ref,
             'topics',ARRAY(SELECT topic_id FROM problem_version_topic WHERE problem_version_id=v.problem_version_id ORDER BY topic_id),
             'tags',ARRAY(SELECT tag_id FROM problem_version_tag WHERE problem_version_id=v.problem_version_id ORDER BY tag_id),
             'comparator',m.mode)) || m.options)::text
           FROM problem_version v JOIN version_control c USING(problem_version_id)
           JOIN comparator_version m USING(comparator_version_id) WHERE v.problem_version_id=?
           """,
                String.class,
                v));
    }

    String save(UUID actor, String p, String version, ObjectNode d) {
        draft(d);
        var input = JSON.convertValue(d, ManagementInput.ProblemDraftInput.class);
        boolean create = version == null;
        String v = create ? UUID.randomUUID().toString() : version;
        if (create) {
            conflict(!db.queryForObject(
                    "SELECT EXISTS(SELECT FROM version_control WHERE problem_id=? AND state='DRAFT')",
                    Boolean.class,
                    p));
            db.update(
                    """
                INSERT INTO problem_version(problem_version_id,problem_id,version_no,title,difficulty,statement,input_spec,
                output_spec,constraints_text,languages,time_limit_ms,memory_limit_mib,edited_by,change_reason)
                SELECT ?,?,coalesce(max(version_no),0)+1,?,?,?,?,?,?,ARRAY(SELECT jsonb_array_elements_text(?::jsonb)),?,?,?,?
                FROM problem_version WHERE problem_id=?
                """,
                    v,
                    p,
                    input.title(),
                    input.difficulty(),
                    input.statement(),
                    input.inputSpec(),
                    input.outputSpec(),
                    input.constraints(),
                    JSON.valueToTree(input.languages()).toString(),
                    input.timeLimitMs(),
                    input.memoryLimitBytes() / MIB,
                    actor,
                    d.path("reason").asText("Initial draft"),
                    p);
        } else {
            conflict(db.update(
                            """
                UPDATE problem_version SET title=?,difficulty=?,statement=?,input_spec=?,output_spec=?,constraints_text=?,
                languages=ARRAY(SELECT jsonb_array_elements_text(?::jsonb)),time_limit_ms=?,memory_limit_mib=?,edited_by=?,change_reason=?
                WHERE problem_version_id=? AND published_at IS NULL
                """,
                            input.title(),
                            input.difficulty(),
                            input.statement(),
                            input.inputSpec(),
                            input.outputSpec(),
                            input.constraints(),
                            JSON.valueToTree(input.languages()).toString(),
                            input.timeLimitMs(),
                            input.memoryLimitBytes() / MIB,
                            actor,
                            d.path("reason").asText("Draft edit"),
                            v)
                    == 1);
            removeLabels(v);
        }
        for (var t : input.topics())
            require(
                    db.update("INSERT INTO problem_version_topic SELECT ?,topic_id FROM topic WHERE topic_id=?", v, t)
                            == 1,
                    "UNKNOWN_TOPIC");
        for (var t : input.tags())
            require(
                    db.update("INSERT INTO problem_version_tag SELECT ?,tag_id FROM tag WHERE tag_id=?", v, t) == 1,
                    "UNKNOWN_TAG");
        var options = d.deepCopy().retain("comparatorTolerance", "numericTokenPositions");
        String mode = input.comparator();
        String implementation = "D08-D6-v1-" + mode;
        UUID comparator = db
                .queryForList(
                        "SELECT comparator_version_id FROM comparator_version WHERE mode=? AND implementation_ref=? AND options=?::jsonb LIMIT 1",
                        UUID.class,
                        mode,
                        implementation,
                        options.toString())
                .stream()
                .findFirst()
                .orElseGet(() -> db.queryForObject(
                        """
            INSERT INTO comparator_version(comparator_version_id,mode,options,comparator_key,version_no,implementation_ref)
            VALUES (gen_random_uuid(),?,?::jsonb,?,nextval('comparator_number'),?)
            RETURNING comparator_version_id
            """,
                        UUID.class,
                        mode,
                        options.toString(),
                        mode,
                        implementation));
        db.update(
                """
            INSERT INTO version_control(problem_version_id,problem_id,state,comparator_version_id,reference_solution_ref)
            VALUES (?,?,'DRAFT',?,?) ON CONFLICT(problem_version_id) DO UPDATE SET
            comparator_version_id=excluded.comparator_version_id,reference_solution_ref=excluded.reference_solution_ref,
            revision=version_control.revision+1,content_revision=version_control.content_revision+1,active_suite=NULL
            """,
                v,
                p,
                comparator,
                input.referenceSolutionRef());
        return v;
    }

    private void removeLabels(String v) {
        db.update("DELETE FROM problem_version_topic WHERE problem_version_id=?", v);
        db.update("DELETE FROM problem_version_tag WHERE problem_version_id=?", v);
    }

    private void removeDraftExamples(String versionId) {
        db.update("DELETE FROM public_example WHERE problem_version_id=?", versionId);
    }

    void delete(Version version) {
        String v = version.problemVersionId();
        conflict(version.state().equals("DRAFT"));
        if (db.queryForObject(
                "SELECT EXISTS(SELECT FROM test_suite_version WHERE problem_version_id=? AND state<>'DRAFT')",
                Boolean.class,
                v)) {
            db.update(
                    "UPDATE version_control SET state='CANCELLED',active_suite=NULL,revision=revision+1 WHERE problem_version_id=?",
                    v);
            return;
        }
        db.update(
                """
            WITH removed AS (DELETE FROM test_case USING test_suite_version s
             WHERE test_case.test_suite_version_id=s.test_suite_version_id AND s.problem_version_id=?
             RETURNING input_ref,expected_output_ref)
            DELETE FROM test_content WHERE content_id IN (SELECT input_ref FROM removed UNION ALL SELECT expected_output_ref FROM removed)
            """,
                v);
        removeDraftExamples(v);
        db.update("DELETE FROM test_suite_version WHERE problem_version_id=?", v);
        removeLabels(v);
        db.update("DELETE FROM version_control WHERE problem_version_id=?", v);
        db.update("DELETE FROM problem_version WHERE problem_version_id=?", v);
        if (!db.queryForObject(
                "SELECT EXISTS(SELECT FROM problem_version WHERE problem_id=?)", Boolean.class, version.problemId())) {
            db.update("DELETE FROM problem_editor WHERE problem_id=?", version.problemId());
            db.update(
                    "DELETE FROM problem WHERE problem_id=? AND state='DRAFT' AND current_version_id IS NULL",
                    version.problemId());
        }
    }

    void transition(Version version, String target) {
        String v = version.problemVersionId();
        String state = version.state();
        if (state.equals("DRAFT")) {
            conflict(target.equals("PUBLISHED"));
            require(version.solution() != null, "REFERENCE_SOLUTION_REQUIRED");
            require(version.testSuiteVersionId() != null, "TEST_SUITE_NOT_VERIFIED");
            conflict(db.update(
                            """
                UPDATE test_suite_version SET state='PUBLISHED' WHERE test_suite_version_id=? AND state='VERIFIED'
                AND content_revision=? AND problem_version_id=?
                """,
                            version.testSuiteVersionId(),
                            version.contentRevision(),
                            v)
                    == 1);
            removeDraftExamples(v);
            db.update(
                    """
                INSERT INTO public_example SELECT ?,row_number() OVER(ORDER BY ordinal),test_suite_version_id,i.body,o.body
                FROM test_case JOIN test_content i ON i.content_id=input_ref JOIN test_content o ON o.content_id=expected_output_ref
                WHERE test_suite_version_id=? AND visibility='SAMPLE'
                """,
                    v,
                    version.testSuiteVersionId());
            db.update("UPDATE problem_version SET published_at=now() WHERE problem_version_id=?", v);
            db.update(
                    "UPDATE problem SET current_version_id=?,state='PUBLISHED' WHERE problem_id=?",
                    v,
                    version.problemId());
        } else {
            conflict((state.equals("PUBLISHED") && Set.of("HIDDEN", "ARCHIVED").contains(target))
                    || (state.equals("HIDDEN")
                            && Set.of("PUBLISHED", "ARCHIVED").contains(target)));
            db.update(
                    "UPDATE problem SET state=? WHERE problem_id=? AND current_version_id=?",
                    target,
                    version.problemId(),
                    v);
        }
        db.update("UPDATE version_control SET state=?,revision=revision+1 WHERE problem_version_id=?", target, v);
    }
}
