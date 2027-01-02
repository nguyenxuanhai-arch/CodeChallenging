package com.codechallenge.learning.classroom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
        properties = {
            "server.ssl.enabled=false",
            "eureka.client.enabled=false",
            "eureka.client.tls.enabled=false",
            "learning.identity-secret=fixture-workload-identity-cc141-test",
            "learning.response-secret=fixture-response-safekeeping-cc141-test",
            "EUREKA_CLIENT_TLS_TRUST_STORE=file:unused.p12",
            "EUREKA_CLIENT_TLS_TRUST_STORE_PASSWORD=fixture"
        })
@AutoConfigureMockMvc
class LabHttpTests {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcTemplate db;

    @Autowired
    private Labs labs;

    @MockitoBean
    private ClassroomIdentity identity;

    @MockitoBean
    private LabPeers peers;

    private UUID owner, student, membership, clazz;
    private String root;
    private static final String VERSION = "fixture-problem-v1";

    @BeforeEach
    void setup() {
        owner = UUID.randomUUID();
        student = UUID.randomUUID();
        clazz = UUID.randomUUID();
        membership = UUID.randomUUID();
        root = "/api/v1/classes/" + clazz;
        db.update("INSERT INTO learning_class(class_id,title,created_by) VALUES (?,'Lớp giả CC-141',?)", clazz, owner);
        db.update(
                "INSERT INTO class_membership(membership_id,class_id,user_id) VALUES (?,?,?)",
                membership,
                clazz,
                student);
        db.update(
                "INSERT INTO class_membership_revision(membership_id,revision_no,role,state,changed_by,reason) VALUES (?,1,'STUDENT','ACTIVE',?,'fixture')",
                membership,
                owner);
        when(identity.current(any()))
                .thenAnswer(c -> actor(
                        "Bearer student".equals(((HttpHeaders) c.getArgument(0)).getFirst("Authorization"))
                                ? student
                                : owner));
        when(peers.metadata(any(), anyString()))
                .thenReturn(json.valueToTree(Map.of(
                        "problemId",
                        "fixture-problem",
                        "problemVersionId",
                        VERSION,
                        "title",
                        "Tổng hai số",
                        "testSuiteVersionId",
                        "fixture-suite-v1",
                        "gradingConfigId",
                        "fixture-grading-v1",
                        "languages",
                        List.of("C", "JAVA"),
                        "eligibleModes",
                        List.of("ALL_OR_NOTHING", "PARTIAL", "SUBTASK"),
                        "testCaseIds",
                        List.of("test-a", "test-b"),
                        "groupKeys",
                        List.of("basic", "edge"),
                        "groups",
                        Map.of("basic", List.of("test-a"), "edge", List.of("test-b")))));
    }

    private ClassroomIdentity.Actor actor(UUID user) {
        return new ClassroomIdentity.Actor(
                true, user, user.equals(owner) ? List.of("INSTRUCTOR") : List.of(), null, null, null, null, null);
    }

    private Map<String, Object> input(String mode) {
        var item = new java.util.HashMap<String, Object>(Map.of(
                "problemVersionId",
                VERSION,
                "mode",
                mode,
                "maxScore",
                "10",
                "languages",
                List.of("C"),
                "aiPolicy",
                Map.of(
                        "preset",
                        "LIMITED",
                        "allowedFunctions",
                        List.of("AI-01", "AI-02", "AI-03"),
                        "maxHintLevel",
                        2,
                        "reason",
                        "Lab có điểm")));
        item.put(
                "weights",
                mode.equals("SUBTASK")
                        ? List.of(Map.of("groupKey", "basic", "weight", "4"), Map.of("groupKey", "edge", "weight", "6"))
                        : List.of());
        return new java.util.HashMap<>(Map.of(
                "title",
                "Lab một",
                "opensAt",
                Instant.now().minusSeconds(60).toString(),
                "deadlineAt",
                Instant.now().plusSeconds(3600).toString(),
                "timeZone",
                "Asia/Ho_Chi_Minh",
                "maxScore",
                "10",
                "audienceMembershipIds",
                List.of(membership),
                "items",
                List.of(item)));
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.header("Authorization", "Bearer owner")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType("application/json")
                .content(json.writeValueAsString(body));
    }

    private JsonNode assign(String mode) throws Exception {
        return json.readTree(mvc.perform(body(post(root + "/labs"), input(mode)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    @Test
    void serverDraftIsPrivateAndRejectsStaleRevision() throws Exception {
        var response = mvc.perform(body(post(root + "/lab-drafts"), Map.of("title", "Nháp chưa đủ cấu hình")))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse();
        var draft = json.readTree(response.getContentAsString());
        String path = root + "/lab-drafts/" + draft.path("draftId").asText();
        mvc.perform(get(path).header("Authorization", "Bearer owner")).andExpect(status().isOk());
        mvc.perform(get(path).header("Authorization", "Bearer student")).andExpect(status().isNotFound());
        mvc.perform(body(put(path), input("PARTIAL")).header("If-Match", "\"9\""))
                .andExpect(status().isPreconditionFailed());
        mvc.perform(body(put(path), input("PARTIAL")).header("If-Match", response.getHeader("ETag")))
                .andExpect(status().isOk());
        mvc.perform(body(post(path + "/publications"), Map.of()).header("If-Match", "\"2\""))
                .andExpect(status().isCreated());
        mvc.perform(body(put(path), input("PARTIAL")).header("If-Match", "\"3\""))
                .andExpect(status().isConflict());
    }

    @Test
    void invalidTotalsAndGroupsRollbackWithoutEvents() throws Exception {
        var invalid = input("SUBTASK");
        invalid.put("maxScore", "9");
        mvc.perform(body(post(root + "/labs"), invalid)).andExpect(status().isUnprocessableEntity());
        invalid = input("SUBTASK");
        ((Map<String, Object>) ((List<?>) invalid.get("items")).getFirst())
                .put("weights", List.of(Map.of("groupKey", "basic", "weight", "10")));
        mvc.perform(body(post(root + "/labs"), invalid)).andExpect(status().isUnprocessableEntity());
        assertThat(db.queryForObject("SELECT count(*) FROM lab WHERE class_id=?", Integer.class, clazz))
                .isZero();
    }

    @Test
    void assignmentPinsAllModesAndReplaysOnePublication() throws Exception {
        for (String mode : List.of("ALL_OR_NOTHING", "PARTIAL", "SUBTASK")) {
            var input = input(mode);
            String key = UUID.randomUUID().toString();
            String one = mvc.perform(body(post(root + "/labs"), input).with(request -> {
                        request.removeHeader("Idempotency-Key");
                        request.addHeader("Idempotency-Key", key);
                        return request;
                    }))
                    .andExpect(status().isCreated())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            String two = mvc.perform(body(post(root + "/labs"), input).with(request -> {
                        request.removeHeader("Idempotency-Key");
                        request.addHeader("Idempotency-Key", key);
                        return request;
                    }))
                    .andExpect(status().isCreated())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            assertThat(json.readTree(two)).isEqualTo(json.readTree(one));
            assertThat(one).doesNotContain("test-a", "test-b", "testCaseIds", "testRefs");
        }
        assertThat(db.queryForObject("SELECT count(*) FROM lab WHERE class_id=?", Integer.class, clazz))
                .isEqualTo(3);
        assertThat(db.queryForObject(
                        "SELECT count(*) FROM lab_outbox o JOIN lab l USING(lab_id) WHERE l.class_id=?",
                        Integer.class,
                        clazz))
                .isEqualTo(3);
    }

    @Test
    void permitBeforeRevocationReplaysButNewOperationIsDenied() throws Exception {
        var lab = assign("SUBTASK");
        UUID item = UUID.fromString(lab.path("items").get(0).path("labItemId").asText());
        UUID op = UUID.randomUUID();
        var input = new LabInput.AdmissionInput(op, student, VERSION, "C", "fingerprint-a");
        var permit = labs.admit(student, item, op, input);
        db.update(
                "UPDATE class_membership_revision SET state='LEFT' WHERE membership_id=? AND superseded_at IS NULL",
                membership);
        assertThat(labs.admit(student, item, op, input)).isEqualTo(permit);
        UUID next = UUID.randomUUID();
        assertThatThrownBy(() -> labs.admit(
                        student, item, next, new LabInput.AdmissionInput(next, student, VERSION, "C", "fingerprint-b")))
                .isInstanceOf(LabError.class);
        assertThatThrownBy(() -> labs.admit(
                        student, item, op, new LabInput.AdmissionInput(op, student, VERSION, "C", "different")))
                .hasMessage("ADMISSION_INPUT_MISMATCH");
    }

    @Test
    void decimalSubtaskScoringSurvivesAdmissionStorageAndReplay() throws Exception {
        when(peers.metadata(any(), anyString()))
                .thenReturn(json.valueToTree(Map.of(
                        "problemId",
                        "fixture-problem",
                        "problemVersionId",
                        VERSION,
                        "title",
                        "Tổng hai số",
                        "testSuiteVersionId",
                        "fixture-suite-v1",
                        "gradingConfigId",
                        "fixture-grading-v1",
                        "languages",
                        List.of("C", "JAVA"),
                        "eligibleModes",
                        List.of("ALL_OR_NOTHING", "PARTIAL", "SUBTASK"),
                        "testCaseIds",
                        List.of("test-a", "test-b", "test-c"),
                        "groupKeys",
                        List.of("basic", "edge", "boundary"),
                        "groups",
                        Map.of(
                                "basic", List.of("test-a"),
                                "edge", List.of("test-b"),
                                "boundary", List.of("test-c")))));
        var request = input("SUBTASK");
        request.put("maxScore", "1");
        var item = (Map<String, Object>) ((List<?>) request.get("items")).getFirst();
        item.put("maxScore", "1");
        item.put(
                "weights",
                List.of(
                        Map.of("groupKey", "basic", "weight", "0.33333333333333333"),
                        Map.of("groupKey", "edge", "weight", "0.33333333333333333"),
                        Map.of("groupKey", "boundary", "weight", "0.33333333333333334")));
        var assignment = json.readTree(mvc.perform(body(post(root + "/labs"), request))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
        UUID labItem = UUID.fromString(
                assignment.path("items").get(0).path("labItemId").asText());
        UUID operation = UUID.randomUUID();
        var admission = labs.admit(
                student,
                labItem,
                operation,
                new LabInput.AdmissionInput(operation, student, VERSION, "C", "precise-scoring"));
        var expected = List.of(
                new BigDecimal("0.33333333333333333"),
                new BigDecimal("0.33333333333333333"),
                new BigDecimal("0.33333333333333334"));
        var points = java.util.stream.IntStream.range(
                        0, admission.path("scoring").path("groups").size())
                .mapToObj(index -> admission
                        .path("scoring")
                        .path("groups")
                        .get(index)
                        .path("points")
                        .decimalValue())
                .toList();
        assertThat(points).containsExactlyElementsOf(expected);
        assertThat(points.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(labs.admit(
                        student,
                        labItem,
                        operation,
                        new LabInput.AdmissionInput(operation, student, VERSION, "C", "precise-scoring")))
                .isEqualTo(admission);
    }

    @Test
    void onlyExplicitRestoreGrantsNewMembershipRevision() throws Exception {
        var lab = assign("PARTIAL");
        UUID labId = UUID.fromString(lab.path("labId").asText());
        db.update(
                "UPDATE class_membership_revision SET superseded_at=clock_timestamp() WHERE membership_id=? AND superseded_at IS NULL",
                membership);
        db.update(
                "INSERT INTO class_membership_revision(membership_id,revision_no,role,state,changed_by,reason) VALUES (?,2,'STUDENT','LEFT',?,'Rời lớp')",
                membership,
                owner);
        db.update(
                "UPDATE class_membership_revision SET superseded_at=clock_timestamp() WHERE membership_id=? AND superseded_at IS NULL",
                membership);
        db.update(
                "INSERT INTO class_membership_revision(membership_id,revision_no,role,state,changed_by,reason) VALUES (?,3,'STUDENT','ACTIVE',?,'Quay lại')",
                membership,
                owner);
        assertThat(labs.versionAccess(student, VERSION).path("allowed").asBoolean())
                .isFalse();
        labs.restore(
                actor(owner),
                clazz,
                UUID.randomUUID().toString(),
                new LabInput.Restore(membership, labId, "Xác nhận lại"));
        assertThat(labs.versionAccess(student, VERSION).path("allowed").asBoolean())
                .isTrue();
        assertThat(db.queryForObject(
                        "SELECT count(*) FROM lab_outbox WHERE lab_id=? AND event_type='LabAssigned'",
                        Integer.class,
                        labId))
                .isEqualTo(2);
        assertThat(labs.versionAccess(UUID.randomUUID(), VERSION)
                        .path("allowed")
                        .asBoolean())
                .isFalse();
    }

    @Test
    void activeMembershipRevisionDoesNotRevokeLab() throws Exception {
        var lab = assign("PARTIAL");
        db.update(
                "UPDATE class_membership_revision SET superseded_at=clock_timestamp() WHERE membership_id=? AND superseded_at IS NULL",
                membership);
        db.update(
                "INSERT INTO class_membership_revision(membership_id,revision_no,role,state,changed_by,reason) VALUES (?,2,'STUDENT','ACTIVE',?,'Đổi nhóm')",
                membership,
                owner);
        assertThat(labs.versionAccess(student, VERSION).path("allowed").asBoolean())
                .isTrue();
        mvc.perform(get(root + "/labs").header("Authorization", "Bearer student"))
                .andExpect(status().isOk());
        assertThat(db.queryForObject(
                        "SELECT count(*) FROM lab_outbox WHERE lab_id=?::uuid AND event_type='LabAccessRevoked'",
                        Integer.class,
                        lab.path("labId").asText()))
                .isZero();
    }

    @Test
    void deadlineExtensionHasHistoryAndCannotShortenOrReopen() throws Exception {
        var lab = assign("PARTIAL");
        String path = root + "/labs/" + lab.path("labId").asText() + "/deadline-versions";
        mvc.perform(body(
                                post(path),
                                Map.of(
                                        "deadlineAt",
                                        Instant.now().plusSeconds(60).toString(),
                                        "reason",
                                        "Rút ngắn"))
                        .header("If-Match", "\"1\""))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(body(
                                post(path),
                                Map.of(
                                        "deadlineAt",
                                        Instant.now().plusSeconds(7200).toString(),
                                        "reason",
                                        "Gia hạn chung"))
                        .header("If-Match", "\"1\""))
                .andExpect(status().isCreated());
        mvc.perform(body(
                                post(path),
                                Map.of(
                                        "deadlineAt",
                                        Instant.now().plusSeconds(9000).toString(),
                                        "reason",
                                        "Bản cũ"))
                        .header("If-Match", "\"1\""))
                .andExpect(status().isPreconditionFailed());
        db.update(
                "UPDATE lab_deadline_version SET due_at=clock_timestamp()-interval '1 second' WHERE lab_id=?::uuid",
                lab.path("labId").asText());
        mvc.perform(body(
                                post(path),
                                Map.of(
                                        "deadlineAt",
                                        Instant.now().plusSeconds(9000).toString(),
                                        "reason",
                                        "Mở lại"))
                        .header("If-Match", "\"2\""))
                .andExpect(status().isConflict());
    }

    @Test
    void cc142ReservedReceiptsRemainPendingAndRejectChangedReplay() throws Exception {
        UUID lab = UUID.fromString(assign("PARTIAL").path("labId").asText()),
                op = UUID.randomUUID(),
                reserved = UUID.randomUUID();
        var input = new LabInput.GradeInput("receipts-fingerprint", List.of(reserved));
        var first = labs.register(lab, op, input);
        assertThat(labs.register(lab, op, input)).isEqualTo(first);
        assertThat(first.path("state").asText()).isEqualTo("PENDING");
        assertThatThrownBy(() -> labs.register(lab, op, new LabInput.GradeInput("changed", List.of(reserved))))
                .hasMessage("OPERATION_INPUT_MISMATCH");
    }

    @Test
    void lateAdmissionKeepsPracticeRightAndExpiredPermitCannotBeRenewed() throws Exception {
        var lab = assign("PARTIAL");
        UUID labId = UUID.fromString(lab.path("labId").asText());
        UUID item = UUID.fromString(lab.path("items").get(0).path("labItemId").asText());
        db.update("UPDATE lab_deadline_version SET due_at=clock_timestamp()-interval '1 second' WHERE lab_id=?", labId);
        UUID op = UUID.randomUUID();
        var input = new LabInput.AdmissionInput(op, student, VERSION, "C", "late-fingerprint");
        assertThat(labs.admit(student, item, op, input).path("allowLate").asBoolean())
                .isTrue();
        db.update("UPDATE lab_admission SET expires_at=clock_timestamp()-interval '1 second' WHERE operation_id=?", op);
        assertThatThrownBy(() -> labs.admit(student, item, op, input)).hasMessage("ADMISSION_EXPIRED");
    }
}
