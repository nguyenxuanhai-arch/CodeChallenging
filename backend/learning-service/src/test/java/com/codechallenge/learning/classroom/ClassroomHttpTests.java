package com.codechallenge.learning.classroom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
        properties = {
            "server.ssl.enabled=false",
            "eureka.client.enabled=false",
            "eureka.client.tls.enabled=false",
            "learning.identity-secret=fixture-workload-identity-cc139-test",
            "learning.response-secret=fixture-response-safekeeping-cc139-test",
            "EUREKA_CLIENT_TLS_TRUST_STORE=file:unused.p12",
            "EUREKA_CLIENT_TLS_TRUST_STORE_PASSWORD=fixture",
        })
@AutoConfigureMockMvc
class ClassroomHttpTests {
    private static final String CLASSES = "/api/v1/classes";
    private static final String JOIN = "/api/v1/class-memberships";
    private final UUID owner = UUID.randomUUID();
    private final UUID anotherOwner = UUID.randomUUID();
    private final UUID student = UUID.randomUUID();
    private final UUID assistant = UUID.randomUUID();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcClient db;

    @MockitoBean
    private ClassroomIdentity identity;

    @BeforeEach
    void setup() {
        when(identity.current(any())).thenAnswer(call -> {
            HttpHeaders headers = call.getArgument(0);
            String token = headers.getFirst(HttpHeaders.AUTHORIZATION);
            return switch (token == null ? "" : token) {
                case "Bearer owner" -> actor(owner, "INSTRUCTOR");
                case "Bearer another" -> actor(anotherOwner, "INSTRUCTOR");
                case "Bearer student" -> actor(student);
                case "Bearer assistant" -> actor(assistant);
                case "Bearer offline" -> throw ClassroomError.unavailable();
                default -> throw ClassroomError.unauthorized();
            };
        });
    }

    @Test
    void ac1InstructorCreatesArchivesAndRevokesWithoutDroppingMembership() throws Exception {
        String key = key();
        mvc.perform(body(post(CLASSES), "student", Map.of("title", "Trái quyền"))
                        .header("X-User-Roles", "INSTRUCTOR"))
                .andExpect(status().isForbidden());
        var created = create("owner", key);
        String clazz = classPath(created);
        assertThat(classPath(create("owner", key))).isEqualTo(clazz);
        var invite = invite(clazz, "owner");
        var member = join(code(invite), "student", key(), 200);
        mvc.perform(as(delete(clazz + "/invitations/" + field(invite, "invitationId")), "another"))
                .andExpect(status().isNotFound());
        mvc.perform(as(delete(clazz + "/invitations/" + field(invite, "invitationId")), "owner"))
                .andExpect(status().isNoContent());
        assertThat(field(join(code(invite), "student", key(), 200), "membershipId"))
                .isEqualTo(field(member, "membershipId"));
        var pending = invite(clazz, "owner");
        mvc.perform(body(post(clazz + "/archivals"), "owner", Map.of("reason", "Kết thúc kỳ")))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(body(post(clazz + "/archivals"), "owner", Map.of("reason", "Kết thúc kỳ"))
                        .header(HttpHeaders.IF_MATCH, "\"99\""))
                .andExpect(status().isPreconditionFailed());
        mvc.perform(body(post(clazz + "/archivals"), "owner", Map.of("reason", "Kết thúc kỳ"))
                        .header(HttpHeaders.IF_MATCH, etag(created)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("ARCHIVED"));
        join(code(pending), "assistant", key(), 404);
        mvc.perform(as(get(clazz), "student"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ARCHIVED"));
        mvc.perform(as(get(clazz + "/invitations"), "owner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").doesNotExist());
    }

    @Test
    void ac2ExpiredAndRevokedCodesCannotEnrollAndRepeatedJoinKeepsOneRecord() throws Exception {
        String clazz = classPath(create("owner", key()));
        var expired = invite(clazz, "owner");
        db.sql("UPDATE class_invitation SET expires_at = clock_timestamp() WHERE invitation_id = ?")
                .param(UUID.fromString(field(expired, "invitationId")))
                .update();
        join(code(expired), "student", key(), 404);
        var revoked = invite(clazz, "owner");
        mvc.perform(as(delete(clazz + "/invitations/" + field(revoked, "invitationId")), "owner"))
                .andExpect(status().isNoContent());
        join(code(revoked), "student", key(), 404);
        assertThat(memberCount(clazz, student)).isZero();
        var usable = invite(clazz, "owner");
        String retry = key();
        try (var threads = Executors.newFixedThreadPool(3)) {
            List<Callable<String>> attempts = List.of(
                    () -> field(join(code(usable), "student", retry, 200), "membershipId"),
                    () -> field(join(code(usable), "student", retry, 200), "membershipId"),
                    () -> field(join(code(usable), "student", key(), 200), "membershipId"));
            var completed = threads.invokeAll(attempts);
            String id = completed.getFirst().get();
            for (var attempt : completed) assertThat(attempt.get()).isEqualTo(id);
        }
        assertThat(memberCount(clazz, student)).isEqualTo(1);
        assertThat(db.sql("SELECT used_count FROM class_invitation WHERE invitation_id = ?")
                        .param(UUID.fromString(field(usable, "invitationId")))
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    void inviteReplayIsProtectedAndNeverDisclosedInListing() throws Exception {
        String clazz = classPath(create("owner", key()));
        String requestKey = key();
        var input = Map.of("expiresAt", future());
        var initial = mvc.perform(as(post(clazz + "/invitations"), "owner")
                        .header("Idempotency-Key", requestKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(input)))
                .andExpect(status().isCreated())
                .andReturn();
        var replay = mvc.perform(as(post(clazz + "/invitations"), "owner")
                        .header("Idempotency-Key", requestKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(input)))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(json(initial)).isEqualTo(json(replay));
        var stored = db.sql("SELECT response FROM classroom_request WHERE actor_id = ? AND request_key = ?")
                .params(owner, requestKey)
                .query(String.class)
                .single();
        assertThat(stored).doesNotContain(code(initial));
        mvc.perform(as(get(clazz + "/invitations"), "owner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").doesNotExist());
    }

    @Test
    void fr13AndCc63Ac4GrantGroupThenRevokeWithinTheSameSession() throws Exception {
        String a = classPath(create("owner", key()));
        String b = classPath(create("another", key()));
        join(code(invite(a, "owner")), "assistant", key(), 200);
        var bStudent = join(code(invite(b, "another")), "student", key(), 200);
        String group = field(group(b, "another", "Nhóm 1"), "groupId");
        String outside = field(group(b, "another", "Nhóm 2"), "groupId");
        String studentPath = b + "/memberships/" + field(bStudent, "membershipId");
        mvc.perform(body(put(studentPath), "another", change("STUDENT", "ACTIVE", List.of(group, outside)))
                        .header(HttpHeaders.IF_MATCH, etag(bStudent)))
                .andExpect(status().isOk());
        var assigned = mvc.perform(body(
                        post(b + "/teaching-assistant-assignments"),
                        "another",
                        Map.of("userId", assistant, "groupIds", List.of(group), "reason", "Phụ trách nhóm 1")))
                .andExpect(status().isCreated())
                .andReturn();
        String assistantPath = b + "/memberships/" + field(assigned, "membershipId");
        mvc.perform(as(get(studentPath), "assistant"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupIds.length()").value(1))
                .andExpect(jsonPath("$.groupIds[0]").value(group));
        mvc.perform(as(get(b + "/memberships").param("groupId", outside), "assistant"))
                .andExpect(status().isNotFound());
        join(code(invite(b, "another")), "assistant", key(), 409);
        mvc.perform(body(put(assistantPath), "another", change("TEACHING_ASSISTANT", "REMOVED", List.of()))
                        .header(HttpHeaders.IF_MATCH, etag(assigned)))
                .andExpect(status().isOk());
        mvc.perform(as(get(studentPath), "assistant")).andExpect(status().isNotFound());
        mvc.perform(as(get(b + "/memberships"), "assistant")).andExpect(status().isNotFound());
        mvc.perform(as(get(a), "assistant")).andExpect(status().isOk());
    }

    @Test
    void followingLeaveReusesMembershipButRemovalNeedsInstructor() throws Exception {
        String clazz = classPath(create("owner", key()));
        String code = code(invite(clazz, "owner"));
        var created = join(code, "student", key(), 200);
        mvc.perform(as(delete(clazz + "/me/membership"), "student")).andExpect(status().isNoContent());
        var rejoined = join(code, "student", key(), 200);
        assertThat(field(rejoined, "membershipId")).isEqualTo(field(created, "membershipId"));
        String member = clazz + "/memberships/" + field(rejoined, "membershipId");
        mvc.perform(body(put(member), "owner", change("STUDENT", "REMOVED", List.of()))
                        .header(HttpHeaders.IF_MATCH, etag(rejoined)))
                .andExpect(status().isOk());
        join(code, "student", key(), 404);
        assertThat(memberCount(clazz, student)).isEqualTo(1);
    }

    @Test
    void dependenciesAndInvalidIdentityFailClosed() throws Exception {
        mvc.perform(body(post(CLASSES), "offline", Map.of("title", "Không được tạo")))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(body(post(CLASSES), "admission", Map.of("title", "Không được tạo bằng token admission")))
                .andExpect(status().isUnauthorized());
        assertThat(db.sql("SELECT count(*) FROM learning_class WHERE title = ?")
                        .param("Không được tạo bằng token admission")
                        .query(Long.class)
                        .single())
                .isZero();
        mvc.perform(as(get(CLASSES), "expired").header("X-User-Id", owner.toString()))
                .andExpect(status().isUnauthorized());
        assertThat(db.sql("SELECT count(*) FROM learning_class WHERE title = ?")
                        .param("Không được tạo")
                        .query(Long.class)
                        .single())
                .isZero();
        String clazz = classPath(create("owner", key()));
        String group = field(group(clazz, "owner", "Thực hành"), "groupId");
        doThrow(ClassroomError.unavailable()).when(identity).requireActiveAccount(assistant);
        mvc.perform(body(
                        post(clazz + "/teaching-assistant-assignments"),
                        "owner",
                        Map.of("userId", assistant, "groupIds", List.of(group), "reason", "Tài khoản")))
                .andExpect(status().isServiceUnavailable());
        assertThat(memberCount(clazz, assistant)).isZero();
    }

    private ClassroomIdentity.Actor actor(UUID id, String... roles) {
        return new ClassroomIdentity.Actor(true, id, List.of(roles), null, null, null, null, null);
    }

    private long memberCount(String clazz, UUID user) {
        return db.sql("SELECT count(*) FROM class_membership WHERE class_id = ? AND user_id = ?")
                .params(UUID.fromString(clazz.substring(CLASSES.length() + 1)), user)
                .query(Long.class)
                .single();
    }

    private MvcResult create(String user, String key) throws Exception {
        return mvc.perform(as(post(CLASSES), user)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Lập trình Java\"}"))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private MvcResult group(String clazz, String user, String name) throws Exception {
        return mvc.perform(body(post(clazz + "/groups"), user, Map.of("name", name)))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private MvcResult invite(String clazz, String user) throws Exception {
        return mvc.perform(body(post(clazz + "/invitations"), user, Map.of("expiresAt", future())))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private MvcResult join(String code, String user, String key, int expected) throws Exception {
        return mvc.perform(as(post(JOIN), user)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", code))))
                .andExpect(status().is(expected))
                .andReturn();
    }

    private String future() {
        return OffsetDateTime.now(ZoneOffset.UTC).plusDays(1).toString();
    }

    private Map<String, Object> change(String role, String state, List<String> groups) {
        return Map.of("role", role, "state", state, "groupIds", groups, "reason", "Cập nhật phân công");
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder builder, String user, Object input)
            throws Exception {
        return as(builder, user)
                .header("Idempotency-Key", key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(input));
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder builder, String user) {
        return builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + user);
    }

    private String key() {
        return UUID.randomUUID().toString();
    }

    private String etag(MvcResult result) {
        return result.getResponse().getHeader(HttpHeaders.ETAG);
    }

    private String classPath(MvcResult result) throws Exception {
        return CLASSES + "/" + field(result, "classId");
    }

    private String code(MvcResult result) throws Exception {
        return field(result, "code");
    }

    private JsonNode json(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private String field(MvcResult result, String field) throws Exception {
        return json(result).get(field).asText();
    }
}
