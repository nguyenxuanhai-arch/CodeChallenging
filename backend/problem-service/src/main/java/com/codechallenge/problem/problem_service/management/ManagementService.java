package com.codechallenge.problem.problem_service.management;

import static com.codechallenge.problem.problem_service.management.ManagementError.conflict;
import static com.codechallenge.problem.problem_service.management.ManagementError.denied;
import static com.codechallenge.problem.problem_service.management.ManagementError.missing;
import static com.codechallenge.problem.problem_service.management.ManagementError.require;
import static com.codechallenge.problem.problem_service.management.ManagementInput.JSON;
import static com.codechallenge.problem.problem_service.management.ManagementInput.fields;
import static com.codechallenge.problem.problem_service.management.ManagementInput.id;
import static com.codechallenge.problem.problem_service.management.ManagementInput.reason;
import static com.codechallenge.problem.problem_service.management.ManagementInput.suite;

import com.codechallenge.problem.problem_service.catalog.CatalogIdentity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class ManagementService {
    record Reply(int status, String etag, JsonNode body) {
        @Override
        public String toString() {
            return "Reply[" + status + "]";
        }
    }

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final VersionStore versions;
    private final SuiteStore suites;
    private final CatalogIdentity identity;
    private final JudgingClient judging;
    private final ReplayStore replay;

    ManagementService(
            JdbcTemplate db,
            TransactionTemplate tx,
            VersionStore versions,
            SuiteStore suites,
            CatalogIdentity identity,
            JudgingClient judging) {
        this.db = db;
        this.tx = tx;
        this.versions = versions;
        this.suites = suites;
        this.identity = identity;
        this.judging = judging;
        this.replay = new ReplayStore(db);
    }

    private void audit(String actor, String op, String resource, String reason, boolean allowed) {
        db.update(
                "INSERT INTO management_audit(actor,operation,resource,reason,allowed) VALUES (?,?,?,?,?)",
                actor,
                op,
                resource,
                reason,
                allowed);
    }

    private CatalogIdentity.Inspection admin(HttpHeaders headers) {
        var user = identity.inspect(headers);
        if (user == null) throw new ManagementError(401, "AUTHENTICATION_REQUIRED");
        if (user.roles() == null
                || !user.roles().contains("ADMIN")
                || !user.roles().contains("CONTENT_EDITOR")) {
            audit(user.sub().toString(), "admin", "problems", null, false);
            throw denied();
        }
        return user;
    }

    private void access(UUID actor, String p, String op) {
        var permission = EditorPermission.forOperation(op);
        if (db.queryForList(
                        """
            SELECT 1 FROM problem_editor WHERE problem_id=? AND user_id=? AND (NOT ? OR manage_tests)
            AND (NOT ? OR can_publish) FOR SHARE
            """,
                        Integer.class,
                        p,
                        actor,
                        permission.tests,
                        permission.publish)
                .isEmpty()) throw denied();
    }

    Reply read(HttpHeaders headers, String op, String p, String v, String suite) {
        var principal = admin(headers);
        var actor = principal.sub();
        if (!EditorPermission.forOperation(op).allows(principal.roles())) {
            audit(actor.toString(), op, suite == null ? p : suite, null, false);
            throw denied();
        }
        try {
            return tx.execute(status -> {
                if (op.equals("list")) return new Reply(200, null, versions.list(actor, null));
                if (suite != null) {
                    var s = suites.get(id(suite));
                    access(actor, s.problem(), op);
                    audit(actor.toString(), op, suite, null, true);
                    return new Reply(200, null, suites.admin(s));
                }
                access(actor, id(p), op);
                if (v == null) return new Reply(200, null, versions.list(actor, p));
                var version = versions.get(p, id(v));
                JsonNode body =
                        switch (op) {
                            case "content" -> versions.content(v);
                            case "suites" -> suites.list(v);
                            default -> version.view();
                        };
                return new Reply(200, version.tag(), body);
            });
        } catch (ManagementError failure) {
            audit(actor.toString(), op, suite == null ? p : suite, null, false);
            throw failure;
        }
    }

    SuiteStore.Metadata resolve(HttpHeaders headers, ObjectNode input) {
        judging.submission(headers);
        fields(input, "problemVersionId", "language", "testSuiteVersionId", "comparatorVersionId", "purpose");
        String purpose = input.path("purpose").textValue();
        boolean fresh = "PRACTICE".equals(purpose);
        require(fresh || "LAB".equals(purpose) || "REJUDGE".equals(purpose), "INVALID_PURPOSE");
        String suite = fresh && !input.has("testSuiteVersionId")
                ? null
                : id(input.path("testSuiteVersionId").textValue());
        var result = suites.metadata(
                id(input.path("problemVersionId").textValue()),
                id(input.path("language").textValue()),
                suite,
                fresh);
        if (input.has("comparatorVersionId"))
            conflict(result.comparatorVersionId()
                    .equals(id(input.path("comparatorVersionId").textValue())));
        return result;
    }

    JsonNode runner(HttpHeaders headers, String suite, String attempt, long generation) {
        String worker = "unverified";
        try {
            worker = judging.worker(headers);
            var s = suites.get(id(suite));
            if (!s.state().equals("PUBLISHED")) throw denied();
            require(generation > 0, "INVALID_GENERATION");
            id(attempt);
            var lease = judging.lease(attempt, generation, s, worker);
            suites.checkLimits(lease);
            var result = suites.runner(s);
            lease.check(attempt, generation, s, worker);
            audit(worker, "runner", suite + "/" + attempt, null, true);
            return result.put("attemptId", attempt).put("leaseGeneration", generation);
        } catch (ManagementError failure) {
            audit(worker, "runner", suite, null, false);
            throw failure;
        }
    }

    private record Prepared(Reply saved, ObjectNode request) {
        @Override
        public String toString() {
            return "Prepared[redacted]";
        }
    }

    private String lockProblem(String p) {
        return db.queryForList("SELECT state FROM problem WHERE problem_id=? FOR UPDATE", String.class, p).stream()
                .findFirst()
                .orElseThrow(ManagementError::missing);
    }

    private static void checkTag(HttpHeaders headers, VersionStore.Version version) {
        var tags = headers.get(HttpHeaders.IF_MATCH);
        if (tags == null) throw new ManagementError(428, "PRECONDITION_REQUIRED");
        if (!tags.equals(List.of(version.tag()))) throw new ManagementError(412, "STALE_VERSION");
    }

    private Reply verify(HttpHeaders headers, ReplayStore.Key key, String p, String v, String suite, ObjectNode data) {
        fields(data, "reason");
        String why = reason(data);
        UUID owner = UUID.randomUUID();
        Prepared prepared = tx.execute(status -> {
            replay.lock(key);
            String state = lockProblem(p);
            access(key.actor(), p, "verify");
            var prior = replay.saved(key);
            if (prior != null) {
                var tag = prior.remove("_etag");
                return new Prepared(new Reply(201, tag.asText(), prior), null);
            }
            replay.reserve(key, owner);
            conflict(!state.equals("ARCHIVED"));
            var version = versions.get(p, v);
            checkTag(headers, version);
            var s = suites.get(suite);
            if (!s.version().equals(v)) throw missing();
            return new Prepared(null, suites.verificationRequest(version, s));
        });
        if (prepared.saved() != null) return prepared.saved();
        try {
            var receipt = judging.verify(prepared.request());
            var refreshed = admin(headers);
            if (!key.actor().equals(refreshed.sub()) || !EditorPermission.TESTS.allows(refreshed.roles()))
                throw denied();
            return tx.execute(status -> {
                conflict(!lockProblem(p).equals("ARCHIVED"));
                if (replay.release(key, owner) != 1) throw new ManagementError(409, "VERIFICATION_EXPIRED");
                access(key.actor(), p, "verify");
                var version = versions.get(p, v);
                checkTag(headers, version);
                var s = suites.get(suite);
                if (!s.version().equals(v)) throw missing();
                suites.verified(version, s, receipt);
                db.update("UPDATE version_control SET revision=revision+1 WHERE problem_version_id=?", v);
                var current = versions.get(p, v);
                var reply = new Reply(201, current.tag(), current.view());
                replay.commit(key, reply);
                audit(key.actor().toString(), "verify", key.scope(), why, true);
                return reply;
            });
        } catch (RuntimeException error) {
            replay.release(key, owner);
            throw error;
        }
    }

    Reply write(HttpHeaders headers, String op, String p, String v, String suite, ObjectNode data) {
        var principal = admin(headers);
        UUID actor = principal.sub();
        String scope = op + "/" + (p == null ? "" : id(p)) + "/" + (v == null ? "" : id(v)) + "/"
                + (suite == null ? "" : id(suite));
        String key = Set.of("patch", "delete").contains(op) ? null : headers.getFirst("Idempotency-Key");
        if (!EditorPermission.forOperation(op).allows(principal.roles())) {
            audit(actor.toString(), op, scope, null, false);
            throw denied();
        }
        if (!Set.of("patch", "delete").contains(op)
                && (key == null
                        || !key.matches("[A-Za-z0-9._-]{16,128}")
                        || headers.get("Idempotency-Key").size() != 1))
            throw new ManagementError(400, "INVALID_IDEMPOTENCY_KEY");
        var request = key == null ? null : ReplayStore.Key.of(actor, scope, key, data);
        try {
            if (op.equals("verify")) return verify(headers, request, p, v, suite, data);
            return tx.execute(status -> {
                if (request != null) replay.lock(request);
                String state = null;
                if (p != null) {
                    state = lockProblem(p);
                    access(actor, p, op);
                }
                if (key != null) {
                    var prior = replay.saved(request);
                    if (prior != null) {
                        var priorTag = prior.remove("_etag");
                        if (p == null) access(actor, prior.path("problemId").asText(), op);
                        if (op.equals("createSuite")) {
                            String sid = prior.get("testSuiteVersionId").asText();
                            audit(actor.toString(), op, sid, null, true);
                            suites.get(sid);
                            prior.set("cases", suites.cases(sid, false));
                        }
                        return new Reply(201, priorTag == null ? null : priorTag.asText(), prior);
                    }
                }

                if (!op.equals("delete")) conflict(!"ARCHIVED".equals(state));
                var reply = change(principal, headers, op, p, v, suite, data);
                audit(
                        actor.toString(),
                        op,
                        scope + "/" + reply.body().path("problemVersionId").asText() + "/"
                                + reply.body().path("testSuiteVersionId").asText(),
                        data.path("reason").textValue(),
                        true);
                if (request != null) replay.commit(request, reply);
                return reply;
            });
        } catch (ManagementError failure) {
            audit(actor.toString(), op, scope, null, false);
            throw failure;
        }
    }

    private Reply change(
            CatalogIdentity.Inspection principal,
            HttpHeaders headers,
            String op,
            String p,
            String v,
            String suite,
            ObjectNode data) {
        UUID actor = principal.sub();
        if (op.equals("create")) {
            p = UUID.randomUUID().toString();
            db.update("INSERT INTO problem(problem_id,slug,visibility,state) VALUES (?,?,'PUBLIC','DRAFT')", p, p);
            db.update(
                    "INSERT INTO problem_editor VALUES (?,?,?,?)",
                    p,
                    actor,
                    principal.roles().contains("CONTENT_TESTS"),
                    principal.roles().contains("CONTENT_PUBLISH"));
        }
        if (v == null) {
            if (op.equals("newVersion")) reason(data);
            v = versions.save(actor, p, null, data);
        } else {
            var version = versions.get(p, v);
            if (op.equals("createSuite")) {
                var s = suites.get(suites.create(version, actor, data));
                return new Reply(201, null, suites.admin(s));
            }
            checkTag(headers, version);
            if (op.equals("delete")) {
                versions.delete(version);
                return new Reply(204, null, JSON.createObjectNode());
            }
            if (op.equals("patch")) {
                conflict(version.state().equals("DRAFT"));
                versions.save(actor, p, v, data);
            } else {
                reason(data);
                if (op.equals("visibility")) fields(data, "reason", "state");
                else fields(data, "reason");
                switch (op) {
                    case "activate" -> {
                        var s = suites.get(suite);
                        if (!s.version().equals(v)) throw missing();
                        suites.activate(version, s);
                    }
                    case "visibility" -> {
                        String state = data.path("state").asText();
                        require(Set.of("ARCHIVED", "HIDDEN").contains(state), "INVALID_STATE");
                        conflict(!version.state().equals("DRAFT"));
                        versions.transition(version, state);
                    }
                    case "restore", "publish" -> {
                        conflict(version.state().equals(op.equals("restore") ? "HIDDEN" : "DRAFT"));
                        versions.transition(version, "PUBLISHED");
                    }
                    default -> throw missing();
                }
            }
        }
        var version = versions.get(p, v);
        return new Reply(op.equals("patch") ? 200 : 201, version.tag(), version.view());
    }
}
