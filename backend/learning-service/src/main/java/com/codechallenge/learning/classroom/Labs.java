package com.codechallenge.learning.classroom;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Labs {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ObjectReader decimalJson;
    private final ClassroomResponses responses;
    private final LabPeers peers;
    private final int permitSeconds;

    Labs(
            JdbcTemplate db,
            ObjectMapper json,
            ClassroomResponses responses,
            LabPeers peers,
            @Value("${learning.lab-permit-seconds:15}") int permitSeconds) {
        if (permitSeconds < 1 || permitSeconds > 60)
            throw new IllegalArgumentException("Permit TTL must be 1..60 seconds");
        this.db = db;
        this.json = json;
        this.decimalJson = json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        this.responses = responses;
        this.peers = peers;
        this.permitSeconds = permitSeconds;
    }

    private JsonNode parse(String body) {
        try {
            return decimalJson.readTree(body);
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw LabError.fail(503, "INVALID_STORED_CONFIGURATION");
        }
    }

    private String encode(Object body) {
        try {
            return json.writeValueAsString(body);
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw LabError.fail(422, "INVALID_INPUT");
        }
    }

    private Map<String, Object> row(String sql, Object... args) {
        var rows = db.queryForList(sql, args);
        if (rows.isEmpty()) throw LabError.fail(404, "NOT_FOUND");
        return rows.getFirst();
    }

    private Instant now() {
        return db.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
    }

    private static UUID id() {
        return UUID.randomUUID();
    }

    private static UUID uuid(Map<String, Object> row, String field) {
        return (UUID) row.get(field);
    }

    private static Instant time(Map<String, Object> row, String field) {
        return ((Timestamp) row.get(field)).toInstant();
    }

    private Map<String, Object> classroom(UUID clazz) {
        // Same lock as membership revocation and archival in CC-139.
        return row("SELECT * FROM learning_class WHERE class_id=? FOR UPDATE", clazz);
    }

    private Map<String, Object> owner(ClassroomIdentity.Actor actor, UUID clazz, boolean active) {
        var c = classroom(clazz);
        if (!actor.instructor() || !actor.sub().equals(c.get("created_by"))) throw LabError.fail(404, "NOT_FOUND");
        if (active && !"ACTIVE".equals(c.get("state"))) throw LabError.fail(409, "CLASS_ARCHIVED");
        return c;
    }

    private Map<String, Object> lab(UUID clazz, UUID lab) {
        return row(
                """
                SELECT l.*,v.lab_version_id,v.max_score,d.deadline_version_id,d.due_at
                FROM lab l JOIN lab_version v USING(lab_id)
                JOIN LATERAL (SELECT * FROM lab_deadline_version WHERE lab_id=l.lab_id ORDER BY version_no DESC LIMIT 1) d ON true
                WHERE l.class_id=? AND l.lab_id=?
                """,
                clazz,
                lab);
    }

    private Map<String, Object> member(UUID clazz, UUID membership) {
        return row(
                """
                SELECT m.*,r.membership_revision_id FROM class_membership m
                JOIN class_membership_revision r USING(membership_id)
                WHERE m.class_id=? AND m.membership_id=? AND r.superseded_at IS NULL
                  AND r.role='STUDENT' AND r.state='ACTIVE'
                """,
                clazz,
                membership);
    }

    private Map<String, Object> assigned(UUID lab, UUID user) {
        return row(
                """
                SELECT m.membership_id,m.class_id,r.membership_revision_id,a.lab_assignment_id,a.assignment_revision_id
                FROM lab_assignment x JOIN class_membership m USING(membership_id)
                JOIN class_membership_revision r USING(membership_id)
                JOIN lab_assignment_revision a ON a.lab_assignment_id=x.lab_assignment_id
                WHERE x.lab_id=? AND m.user_id=? AND r.superseded_at IS NULL AND a.superseded_at IS NULL
                  AND r.role='STUDENT' AND r.state='ACTIVE'
                  AND NOT EXISTS (SELECT 1 FROM class_membership_revision h
                    JOIN class_membership_revision g ON g.membership_revision_id=a.membership_revision_id
                    WHERE h.membership_id=m.membership_id AND h.revision_no>g.revision_no
                      AND (h.state<>'ACTIVE' OR h.role<>'STUDENT'))
                """,
                lab,
                user);
    }

    private void grant(UUID lab, Map<String, Object> member, UUID actor, String reason) {
        UUID membership = uuid(member, "membership_id");
        db.update(
                "INSERT INTO lab_assignment(lab_id,membership_id) VALUES (?,?) ON CONFLICT DO NOTHING",
                lab,
                membership);
        UUID assignment = uuid(
                row("SELECT lab_assignment_id FROM lab_assignment WHERE lab_id=? AND membership_id=?", lab, membership),
                "lab_assignment_id");
        db.update(
                "UPDATE lab_assignment_revision SET superseded_at=clock_timestamp() WHERE lab_assignment_id=? AND superseded_at IS NULL",
                assignment);
        db.update(
                "INSERT INTO lab_assignment_revision(lab_assignment_id,membership_revision_id,granted_by,reason) VALUES (?,?,?,?)",
                assignment,
                uuid(member, "membership_revision_id"),
                actor,
                reason);
    }

    @Transactional
    public JsonNode saveDraft(
            ClassroomIdentity.Actor actor, UUID clazz, UUID draft, String key, String etag, LabInput input) {
        owner(actor, clazz, true);
        LabError.require(input != null && encode(input).length() <= 1048576, "draft");
        if (draft == null)
            return responses.once(actor.sub(), "lab-draft:" + clazz, key, input, JsonNode.class, () -> {
                UUID created = id();
                db.update(
                        "INSERT INTO lab_draft(draft_id,class_id,created_by,body) VALUES (?,?,?,?::jsonb)",
                        created,
                        clazz,
                        actor.sub(),
                        encode(input));
                return draft(clazz, created);
            });
        var previous = row("SELECT * FROM lab_draft WHERE class_id=? AND draft_id=? FOR UPDATE", clazz, draft);
        tag(etag, ((Number) previous.get("revision_no")).longValue());
        if (previous.get("published_lab_id") != null) throw LabError.fail(409, "LAB_ALREADY_ASSIGNED");
        db.update(
                "UPDATE lab_draft SET body=?::jsonb,revision_no=revision_no+1 WHERE draft_id=?", encode(input), draft);
        return draft(clazz, draft);
    }

    private JsonNode draft(UUID clazz, UUID draft) {
        var value = row("SELECT * FROM lab_draft WHERE class_id=? AND draft_id=?", clazz, draft);
        var result = json.createObjectNode()
                .put("draftId", draft.toString())
                .put("revision", ((Number) value.get("revision_no")).longValue());
        result.set("input", parse(value.get("body").toString()));
        if (value.get("published_lab_id") != null)
            result.put("publishedLabId", value.get("published_lab_id").toString());
        return result;
    }

    @Transactional
    public JsonNode drafts(ClassroomIdentity.Actor actor, UUID clazz, String cursor, int limit) {
        owner(actor, clazz, false);
        String scope = "lab-drafts:" + actor.sub() + ":" + clazz;
        UUID after = responses.after(scope, cursor);
        return page(
                scope,
                limit,
                db.queryForList(
                        "SELECT draft_id FROM lab_draft WHERE class_id=? AND published_lab_id IS NULL AND draft_id>coalesce(?::uuid,'00000000-0000-0000-0000-000000000000') ORDER BY draft_id LIMIT ?",
                        UUID.class,
                        clazz,
                        after,
                        checkedLimit(limit) + 1),
                d -> draft(clazz, d));
    }

    @Transactional
    public JsonNode readDraft(ClassroomIdentity.Actor actor, UUID clazz, UUID draft) {
        owner(actor, clazz, false);
        return draft(clazz, draft);
    }

    @Transactional
    public JsonNode publishDraft(
            ClassroomIdentity.Actor actor, UUID clazz, UUID draft, String key, String etag, HttpHeaders headers) {
        owner(actor, clazz, true);
        return responses.once(
                actor.sub(), "lab-publish:" + draft, key, Map.of("etag", String.valueOf(etag)), JsonNode.class, () -> {
                    var stored =
                            row("SELECT * FROM lab_draft WHERE draft_id=? AND class_id=? FOR UPDATE", draft, clazz);
                    tag(etag, ((Number) stored.get("revision_no")).longValue());
                    if (stored.get("published_lab_id") != null) throw LabError.fail(409, "LAB_ALREADY_ASSIGNED");
                    LabInput input;
                    try {
                        input = json.treeToValue(parse(stored.get("body").toString()), LabInput.class);
                    } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
                        throw LabError.fail(422, "INVALID_INPUT");
                    }
                    var result = create(actor, clazz, input, headers);
                    db.update(
                            "UPDATE lab_draft SET published_lab_id=?::uuid,revision_no=revision_no+1 WHERE draft_id=?",
                            result.path("labId").asText(),
                            draft);
                    return result;
                });
    }

    @Transactional
    public JsonNode assign(ClassroomIdentity.Actor actor, UUID clazz, String key, LabInput input, HttpHeaders headers) {
        owner(actor, clazz, true);
        return responses.once(
                actor.sub(),
                "lab-assign:" + clazz,
                key,
                input,
                JsonNode.class,
                () -> create(actor, clazz, input, headers));
    }

    private JsonNode create(ClassroomIdentity.Actor actor, UUID clazz, LabInput input, HttpHeaders headers) {
        input.validate();
        LabError.require(input.deadlineAt().isAfter(now()), "deadlineAt");
        var members = input.audienceMembershipIds().stream()
                .map(m -> member(clazz, m))
                .toList();
        var metadata = input.items().stream()
                .map(i -> peers.metadata(headers, i.problemVersionId()))
                .toList();
        // Validate every item before the first durable business effect.
        var scoring = java.util.stream.IntStream.range(0, input.items().size())
                .mapToObj(n -> scoring(input.items().get(n), metadata.get(n), "items[" + n + "]"))
                .toList();
        UUID lab = id(), version = id(), deadline = id();
        db.update(
                "INSERT INTO lab(lab_id,class_id,title,opens_at,time_zone,created_by) VALUES (?,?,?,?,?,?)",
                lab,
                clazz,
                input.title().trim(),
                Timestamp.from(input.opensAt()),
                input.timeZone(),
                actor.sub());
        db.update(
                "INSERT INTO lab_version VALUES (?,?,?,?::jsonb,clock_timestamp())",
                version,
                lab,
                new BigDecimal(input.maxScore()),
                encode(input));
        db.update(
                "INSERT INTO lab_deadline_version VALUES (?,?,1,?,?,?,clock_timestamp())",
                deadline,
                lab,
                Timestamp.from(input.deadlineAt()),
                actor.sub(),
                "Giao Lab");
        for (int n = 0; n < input.items().size(); n++) {
            var item = input.items().get(n);
            db.update(
                    "INSERT INTO lab_item_version VALUES (?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb)",
                    id(),
                    id(),
                    lab,
                    version,
                    n + 1,
                    item.problemVersionId(),
                    id(),
                    encode(item),
                    encode(metadata.get(n)),
                    encode(scoring.get(n)));
        }
        members.forEach(m -> grant(lab, m, actor.sub(), "Giao Lab"));
        for (var m : members) {
            var assignment = assigned(lab, uuid(m, "user_id"));
            event(
                    lab,
                    "LabAssigned",
                    json.createObjectNode()
                            .put("classId", clazz.toString())
                            .put("labId", lab.toString())
                            .put(
                                    "labAssignmentRevisionId",
                                    assignment.get("assignment_revision_id").toString())
                            .put("deadlineVersionId", deadline.toString()));
        }
        return view(lab(clazz, lab));
    }

    private ObjectNode scoring(LabInput.Item item, JsonNode metadata, String field) {
        LabError.require(
                metadata.path("testCaseIds").isArray()
                        && !metadata.path("testCaseIds").isEmpty()
                        && metadata.path("eligibleModes").isArray(),
                field);
        var languages = new HashSet<String>();
        metadata.path("languages").forEach(v -> languages.add(v.asText()));
        LabError.require(languages.containsAll(item.languages()), field + ".languages");
        var modes = new HashSet<String>();
        metadata.path("eligibleModes").forEach(v -> modes.add(v.asText()));
        LabError.require(modes.contains(item.mode()), field + ".mode");
        var result = json.createObjectNode().put("mode", item.mode()).put("maximum", new BigDecimal(item.maxScore()));
        var groups = result.putArray("groups");
        if (!item.mode().equals("SUBTASK")) {
            LabError.require(item.weights() == null || item.weights().isEmpty(), field + ".weights");
            return result;
        }
        LabError.require(item.weights() != null && !item.weights().isEmpty(), field + ".weights");
        var keys = new HashSet<String>();
        var refs = new HashSet<String>();
        BigDecimal sum = BigDecimal.ZERO;
        for (var weight : item.weights()) {
            LabError.require(
                    weight != null && weight.groupKey() != null && keys.add(weight.groupKey()), field + ".weights");
            var source = metadata.path("groups").path(weight.groupKey());
            LabError.require(source.isArray() && !source.isEmpty(), field + ".weights");
            var points = LabInput.decimal(weight.weight(), field + ".weights");
            int ordinal = groups.size() + 1;
            var g = groups.addObject().put("ordinal", ordinal).put("points", points);
            g.set("testRefs", source.deepCopy());
            for (var ref : source) LabError.require(ref.isTextual() && refs.add(ref.asText()), field + ".weights");
            sum = sum.add(points);
        }
        var expected = new HashSet<String>();
        metadata.path("testCaseIds").forEach(v -> expected.add(v.asText()));
        LabError.require(
                refs.equals(expected)
                        && keys.size() == metadata.path("groups").size()
                        && sum.compareTo(new BigDecimal(item.maxScore())) == 0,
                field + ".weights");
        return result;
    }

    private void event(UUID lab, String type, JsonNode payload) {
        db.update(
                "INSERT INTO lab_outbox(event_type,lab_id,aggregate_revision,payload) SELECT ?,lab_id,revision_no,?::jsonb FROM lab WHERE lab_id=?",
                type,
                encode(payload),
                lab);
    }

    @Transactional
    public JsonNode metadata(ClassroomIdentity.Actor actor, UUID clazz, String version, HttpHeaders headers) {
        owner(actor, clazz, true);
        var source = peers.metadata(headers, version);
        ObjectNode result = json.createObjectNode();
        for (String field :
                List.of("problemId", "problemVersionId", "title", "languages", "eligibleModes", "groupKeys"))
            if (source.has(field)) result.set(field, source.get(field).deepCopy());
        return result;
    }

    private JsonNode view(Map<String, Object> lab) {
        UUID labId = uuid(lab, "lab_id");
        var result = json.createObjectNode()
                .put("labId", labId.toString())
                .put("classId", lab.get("class_id").toString())
                .put("title", lab.get("title").toString())
                .put("revision", ((Number) lab.get("revision_no")).longValue())
                .put("labVersionId", lab.get("lab_version_id").toString())
                .put("deadlineVersionId", lab.get("deadline_version_id").toString())
                .put("opensAt", time(lab, "opens_at").toString())
                .put("deadlineAt", time(lab, "due_at").toString())
                .put("timeZone", lab.get("time_zone").toString())
                .put("maxScore", lab.get("max_score").toString());
        ArrayNode items = result.putArray("items");
        db.queryForList("SELECT * FROM lab_item_version WHERE lab_id=? ORDER BY ordinal", labId)
                .forEach(i -> {
                    ObjectNode setup = (ObjectNode) parse(i.get("setup").toString());
                    setup.put(
                            "problemId",
                            parse(i.get("metadata").toString())
                                    .path("problemId")
                                    .asText());
                    if (setup.path("weights").isNull()) setup.remove("weights");
                    ObjectNode policy = json.createObjectNode()
                            .put(
                                    "aiPolicyVersionId",
                                    i.get("ai_policy_version_id").toString());
                    ObjectNode policyView = (ObjectNode) setup.remove("aiPolicy");
                    policyView.remove("reason");
                    policy.set("policy", policyView);
                    setup.set("aiPolicy", policy);
                    items.addObject()
                            .put("labItemId", i.get("lab_item_id").toString())
                            .set("setup", setup);
                });
        return result;
    }

    @Transactional
    public JsonNode read(ClassroomIdentity.Actor actor, UUID clazz, UUID id) {
        var c = classroom(clazz);
        var l = lab(clazz, id);
        if (!(actor.instructor() && actor.sub().equals(c.get("created_by")))) assigned(id, actor.sub());
        return view(l);
    }

    @Transactional
    public JsonNode list(ClassroomIdentity.Actor actor, UUID clazz, String cursor, int limit) {
        var c = classroom(clazz);
        boolean owns = actor.instructor() && actor.sub().equals(c.get("created_by"));
        if (!owns)
            row(
                    "SELECT m.membership_id FROM class_membership m JOIN class_membership_revision r USING(membership_id) WHERE m.class_id=? AND m.user_id=? AND r.superseded_at IS NULL AND r.state='ACTIVE'",
                    clazz,
                    actor.sub());
        String scope = "labs:" + actor.sub() + ":" + clazz;
        UUID after = responses.after(scope, cursor);
        var ids = db.queryForList(
                """
                SELECT l.lab_id FROM lab l WHERE l.class_id=? AND l.lab_id>coalesce(?::uuid,'00000000-0000-0000-0000-000000000000')
                  AND (? OR EXISTS (SELECT 1 FROM lab_assignment x JOIN lab_assignment_revision a USING(lab_assignment_id)
                    JOIN class_membership m USING(membership_id) JOIN class_membership_revision r USING(membership_id)
                    WHERE x.lab_id=l.lab_id AND m.user_id=? AND a.superseded_at IS NULL AND r.superseded_at IS NULL
                    AND r.role='STUDENT' AND r.state='ACTIVE'
                    AND NOT EXISTS (SELECT 1 FROM class_membership_revision h
                      JOIN class_membership_revision g ON g.membership_revision_id=a.membership_revision_id
                      WHERE h.membership_id=m.membership_id AND h.revision_no>g.revision_no
                        AND (h.state<>'ACTIVE' OR h.role<>'STUDENT'))))
                ORDER BY l.lab_id LIMIT ?
                """,
                UUID.class,
                clazz,
                after,
                owns,
                actor.sub(),
                checkedLimit(limit) + 1);
        return page(scope, limit, ids, id -> view(lab(clazz, id)));
    }

    private int checkedLimit(int limit) {
        if (limit < 1 || limit > 100) throw LabError.fail(400, "INVALID_LIMIT");
        return limit;
    }

    private JsonNode page(String scope, int limit, List<UUID> ids, java.util.function.Function<UUID, JsonNode> read) {
        checkedLimit(limit);
        var result = json.createObjectNode();
        var items = result.putArray("items");
        ids.stream().limit(limit).map(read).forEach(items::add);
        if (ids.size() > limit) result.put("nextCursor", responses.cursor(scope, ids.get(limit - 1)));
        else result.putNull("nextCursor");
        return result;
    }

    static void tag(String etag, long revision) {
        if (etag == null) throw LabError.fail(428, "PRECONDITION_REQUIRED");
        if (!("\"" + revision + "\"").equals(etag)) throw LabError.fail(412, "STALE_VERSION");
    }

    @Transactional
    public JsonNode extend(
            ClassroomIdentity.Actor actor, UUID clazz, UUID lab, String key, String etag, LabInput.Deadline input) {
        owner(actor, clazz, true);
        return responses.once(actor.sub(), "lab-extend:" + lab, key, input, JsonNode.class, () -> {
            var l = lab(clazz, lab);
            tag(etag, ((Number) l.get("revision_no")).longValue());
            var now = now();
            LabError.require(
                    input.reason() != null
                            && !input.reason().isBlank()
                            && input.reason().length() <= 500,
                    "reason");
            if (now.isBefore(time(l, "opens_at")) || !now.isBefore(time(l, "due_at")))
                throw LabError.fail(409, "LAB_NOT_OPEN");
            LabError.require(input.deadlineAt() != null && input.deadlineAt().isAfter(time(l, "due_at")), "deadlineAt");
            UUID version = id();
            long no = db.queryForObject(
                    "SELECT max(version_no)+1 FROM lab_deadline_version WHERE lab_id=?", Long.class, lab);
            db.update(
                    "INSERT INTO lab_deadline_version VALUES (?,?,?,?,?,?,clock_timestamp())",
                    version,
                    lab,
                    no,
                    Timestamp.from(input.deadlineAt()),
                    actor.sub(),
                    input.reason());
            db.update("UPDATE lab SET revision_no=revision_no+1 WHERE lab_id=?", lab);
            event(
                    lab,
                    "LabDeadlineChanged",
                    json.createObjectNode()
                            .put("labId", lab.toString())
                            .put("deadlineVersionId", version.toString())
                            .put("deadlineVersionNo", no)
                            .put("dueAt", input.deadlineAt().toString()));
            return json.createObjectNode()
                    .put("deadlineVersionId", version.toString())
                    .put("deadlineAt", input.deadlineAt().toString())
                    .put("versionNo", no);
        });
    }

    @Transactional
    public JsonNode restore(ClassroomIdentity.Actor actor, UUID clazz, String key, LabInput.Restore input) {
        owner(actor, clazz, true);
        return responses.once(actor.sub(), "lab-restore:" + clazz, key, input, JsonNode.class, () -> {
            var l = lab(clazz, input.labId());
            LabError.require(
                    input.reason() != null
                            && !input.reason().isBlank()
                            && input.reason().length() <= 500,
                    "reason");
            if (!now().isBefore(time(l, "due_at"))) throw LabError.fail(409, "LAB_CLOSED");
            var m = member(clazz, input.membershipId());
            grant(input.labId(), m, actor.sub(), input.reason());
            db.update("UPDATE lab SET revision_no=revision_no+1 WHERE lab_id=?", input.labId());
            event(
                    input.labId(),
                    "LabAssigned",
                    json.createObjectNode()
                            .put("classId", clazz.toString())
                            .put("labId", input.labId().toString())
                            .put(
                                    "labAssignmentRevisionId",
                                    assigned(input.labId(), uuid(m, "user_id"))
                                            .get("assignment_revision_id")
                                            .toString())
                            .put(
                                    "deadlineVersionId",
                                    l.get("deadline_version_id").toString()));
            return json.createObjectNode()
                    .put("membershipId", input.membershipId().toString())
                    .put("labId", input.labId().toString())
                    .put(
                            "assignmentRevisionId",
                            assigned(input.labId(), uuid(m, "user_id"))
                                    .get("assignment_revision_id")
                                    .toString());
        });
    }

    @Transactional
    public JsonNode admit(UUID user, UUID item, UUID operation, LabInput.AdmissionInput input) {
        if (!operation.equals(input.operationId()) || !user.equals(input.userId()))
            throw LabError.fail(403, "ADMISSION_SUBJECT_MISMATCH");
        LabError.require(
                input.inputFingerprint() != null && input.inputFingerprint().matches("[A-Za-z0-9_-]{1,96}"),
                "inputFingerprint");
        var i = row("SELECT * FROM lab_item_version WHERE lab_item_id=?", item);
        UUID lab = uuid(i, "lab_id");
        UUID clazz = uuid(row("SELECT class_id FROM lab WHERE lab_id=?", lab), "class_id");
        var c = classroom(clazz);
        var l = lab(clazz, lab);
        var now = now();
        var previous = db.queryForList("SELECT * FROM lab_admission WHERE operation_id=?", operation);
        if (!previous.isEmpty()) {
            var p = previous.getFirst();
            if (!user.equals(p.get("user_id"))
                    || !item.equals(p.get("lab_item_id"))
                    || !input.inputFingerprint().equals(p.get("fingerprint")))
                throw LabError.fail(409, "ADMISSION_INPUT_MISMATCH");
            if (!parse(encode(input)).equals(parse(p.get("request").toString())))
                throw LabError.fail(409, "ADMISSION_INPUT_MISMATCH");
            if (!now.isBefore(time(p, "expires_at"))) throw LabError.fail(409, "ADMISSION_EXPIRED");
            return parse(p.get("admission").toString());
        }
        if (!"ACTIVE".equals(c.get("state"))) throw LabError.fail(403, "CLASS_ARCHIVED");
        Map<String, Object> member;
        try {
            member = assigned(lab, user);
        } catch (LabError missing) {
            if (missing.status == 404) throw LabError.fail(403, "LAB_MEMBERSHIP_REVOKED");
            throw missing;
        }
        if (now.isBefore(time(l, "opens_at"))) throw LabError.fail(409, "LAB_NOT_OPEN");
        var setup = parse(i.get("setup").toString());
        var metadata = parse(i.get("metadata").toString());
        LabError.require(
                input.problemVersionId() != null && input.problemVersionId().equals(i.get("problem_version_id")),
                "problemVersionId");
        boolean language = false;
        for (var v : setup.path("languages")) if (v.asText().equals(input.language())) language = true;
        LabError.require(language, "language");
        var result = json.createObjectNode()
                .put("admissionId", id().toString())
                .put("operationId", operation.toString())
                .put("userId", user.toString())
                .put("classId", clazz.toString())
                .put("labId", lab.toString())
                .put("labItemId", item.toString())
                .put("labItemVersionId", i.get("lab_item_version_id").toString())
                .put("labVersionId", i.get("lab_version_id").toString())
                .put("deadlineVersionId", l.get("deadline_version_id").toString())
                .put(
                        "membershipRevisionId",
                        member.get("membership_revision_id").toString())
                .put(
                        "assignmentRevisionId",
                        member.get("assignment_revision_id").toString())
                .put("gradingConfigId", metadata.path("gradingConfigId").asText())
                .put("problemVersionId", input.problemVersionId())
                .put("testSuiteVersionId", metadata.path("testSuiteVersionId").asText())
                .put("aiPolicyVersionId", i.get("ai_policy_version_id").toString())
                .put("authorizedAt", now.toString())
                .put("opensAt", time(l, "opens_at").toString())
                .put("deadlineAt", time(l, "due_at").toString())
                .put("expiresAt", now.plusSeconds(permitSeconds).toString())
                .put("allowLate", true);
        result.set("scoring", parse(i.get("scoring").toString()));
        db.update(
                "INSERT INTO lab_admission VALUES (?,?,?,?,?::jsonb,?::jsonb,?)",
                operation,
                item,
                user,
                input.inputFingerprint(),
                encode(input),
                encode(result),
                Timestamp.from(now.plusSeconds(permitSeconds)));
        return result;
    }

    @Transactional
    public JsonNode versionAccess(UUID user, String version) {
        var candidates = db.queryForList(
                "SELECT DISTINCT l.lab_id,l.class_id,l.created_by FROM lab l JOIN lab_item_version i USING(lab_id) WHERE i.problem_version_id=?",
                version);
        for (var c : candidates) {
            classroom(uuid(c, "class_id"));
            if (user.equals(c.get("created_by"))) return json.createObjectNode().put("allowed", true);
            try {
                assigned(uuid(c, "lab_id"), user);
                return json.createObjectNode().put("allowed", true);
            } catch (LabError missing) {
                if (missing.status != 404) throw missing;
            }
        }
        return json.createObjectNode().put("allowed", false);
    }

    @Transactional
    public JsonNode register(UUID lab, UUID operation, LabInput.GradeInput input) {
        UUID clazz = uuid(row("SELECT class_id FROM lab WHERE lab_id=?", lab), "class_id");
        classroom(clazz);
        LabError.require(
                input.inputFingerprint() != null
                        && input.inputFingerprint().matches("[A-Za-z0-9_-]{1,96}")
                        && input.affectedReceiptIds() != null
                        && !input.affectedReceiptIds().isEmpty()
                        && input.affectedReceiptIds().size() <= 10000
                        && input.affectedReceiptIds().stream().noneMatch(java.util.Objects::isNull)
                        && input.affectedReceiptIds().stream().distinct().count()
                                == input.affectedReceiptIds().size(),
                "affectedReceiptIds");
        db.update(
                "INSERT INTO lab_grade_operation(operation_id,lab_id,fingerprint,affected_receipt_ids) VALUES (?,?,?,?::jsonb) ON CONFLICT DO NOTHING",
                operation,
                lab,
                input.inputFingerprint(),
                encode(input.affectedReceiptIds()));
        var value = row("SELECT * FROM lab_grade_operation WHERE operation_id=?", operation);
        if (!lab.equals(value.get("lab_id"))
                || !input.inputFingerprint().equals(value.get("fingerprint"))
                || !parse(encode(input.affectedReceiptIds()))
                        .equals(parse(value.get("affected_receipt_ids").toString())))
            throw LabError.fail(409, "OPERATION_INPUT_MISMATCH");
        return json.createObjectNode()
                .put("operationId", operation.toString())
                .put("labId", lab.toString())
                .put("registeredAt", time(value, "registered_at").toString())
                .put("state", value.get("state").toString());
    }
}
