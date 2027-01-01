package com.codechallenge.auth.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.codechallenge.auth.account.AccountService;
import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.mail.MailQueue;
import com.codechallenge.auth.mail.ProofMailer;
import com.codechallenge.auth.oauth.OAuthProviders;
import com.codechallenge.auth.oauth.OAuthService;
import com.codechallenge.auth.profile.ProfileOutbox;
import com.codechallenge.auth.security.Tokens;
import com.codechallenge.auth.session.application.SessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;

@SpringBootTest(
        properties = {
            "auth.requests-per-minute=100",
            "auth.origin=https://cc.invalid",
            "auth.google.client-id=fixture",
            "auth.google.client-secret=fixture",
            "auth.github.client-id=fixture",
            "auth.github.client-secret=fixture"
        })
@AutoConfigureMockMvc(
        printOnlyOnFailure = false,
        print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
class AuthApiTests {
    static final String BASE = "/api/v1/auth/";
    static final String ORIGIN = "https://cc.invalid";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate db;

    @Autowired
    AccountService accounts;

    @Autowired
    SessionService sessions;

    @Autowired
    ProfileOutbox outbox;

    @MockitoBean
    ProofMailer mail;

    @MockitoSpyBean
    OAuthProviders providers;

    String email = UUID.randomUUID() + "@example.invalid";
    String password = Tokens.issue();

    @Autowired
    org.springframework.transaction.PlatformTransactionManager transactionManager;

    @BeforeEach
    void isolated() {
        assertEquals("auth_test", db.queryForObject("select current_database()", String.class));
    }

    ResultActions send(String path, Object input) throws Exception {
        return mvc.perform(post(BASE + path).contentType("application/json").content(json.writeValueAsString(input)));
    }

    @Autowired
    MailQueue queue;

    String proof(String purpose) {
        queue.deliver();
        var p = ArgumentCaptor.forClass(String.class);
        verify(mail).send(eq(email), eq(purpose), p.capture());
        return p.getValue();
    }

    Map<String, String> credentials() {
        return Map.of("email", email, "password", password);
    }

    private static final String BROWSER = "__Host-cc_registration";

    Cookie register(Map<String, String> input) throws Exception {
        var header = send("registrations", input)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andReturn()
                .getResponse()
                .getHeader("Set-Cookie");
        assertTrue(header.startsWith(BROWSER + "=")
                && header.contains("Secure")
                && header.contains("HttpOnly")
                && header.contains("SameSite=Strict")
                && header.contains("Max-Age=900")
                && header.contains("Path=/"));
        return new Cookie(BROWSER, header.split(";", 2)[0].substring(BROWSER.length() + 1));
    }

    ResultActions confirm(Cookie browser, String proof) throws Exception {
        return mvc.perform(post(BASE + "email-verifications")
                .cookie(browser)
                .contentType("application/json")
                .content(json.writeValueAsString(Map.of("proof", proof))));
    }

    String nextProof() {
        queue.deliver();
        var p = ArgumentCaptor.forClass(String.class);
        verify(mail, org.mockito.Mockito.times(2)).send(eq(email), eq("VERIFY"), p.capture());
        return p.getValue();
    }

    void active() throws Exception {
        var browser = register(credentials());
        confirm(browser, proof("VERIFY")).andExpect(status().isNoContent());
    }

    @Test
    void mailRetry() throws Exception {
        send("registrations", credentials()).andExpect(status().isAccepted());
        org.mockito.Mockito.doThrow(AuthError.unavailable())
                .doNothing()
                .when(mail)
                .send(eq(email), eq("VERIFY"), anyString());
        queue.deliver();
        assertEquals(
                1,
                db.queryForObject(
                        "select count(*) from auth_v1.pending_registration join auth_v1.account using(user_id) where email_key=?",
                        Integer.class,
                        email));
        db.update(
                "update auth_v1.pending_registration set ready_at=now() where user_id=(select user_id from auth_v1.account where email_key=?)",
                email);
        queue.deliver();
        verify(mail, org.mockito.Mockito.times(2)).send(eq(email), eq("VERIFY"), anyString());
    }

    @Test
    void passwordChangeAndPaging() throws Exception {
        active();
        var a = accounts.login(email, password);
        accounts.login(email, password);
        String bearer = "Bearer " + a.session().accessToken();
        var page = sessions.list(bearer, 1, null);
        assertEquals(1, page.items().size());
        assertEquals(1, sessions.list(bearer, 1, page.nextCursor()).items().size());
        String replacement = Tokens.issue();
        mvc.perform(post(BASE + "password-changes")
                        .header("Authorization", bearer)
                        .contentType("application/json")
                        .content(json.writeValueAsString(
                                Map.of("currentPassword", password, "newPassword", replacement))))
                .andExpect(status().isNoContent());
        assertThrows(AuthError.class, () -> sessions.refresh(a.refresh()));
        accounts.login(email, replacement);
    }

    @Test
    void concurrentRefresh() throws Exception {
        active();
        var a = accounts.login(email, password);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> attempt = () -> {
                try {
                    sessions.refresh(a.refresh());
                    return 1;
                } catch (AuthError error) {
                    assertEquals(401, error.status);
                    return 0;
                }
            };
            var first = executor.submit(attempt);
            var second = executor.submit(attempt);
            assertEquals(1, first.get() + second.get());
        }
    }

    @Test
    void emailProofAloneMustNotActivateEarlierPassword() throws Exception {
        send("registrations", credentials()).andExpect(status().isAccepted());
        String proof = proof("VERIFY");
        send("registrations", Map.of("email", email, "password", Tokens.issue()))
                .andExpect(status().isAccepted());
        nextProof();
        send("email-verifications", Map.of("proof", proof)).andExpect(status().isUnprocessableEntity());
        send("sessions", credentials()).andExpect(status().isUnauthorized());
    }

    @Test
    void registration() throws Exception {
        send("registrations", Map.of("email", email, "password", password, "role", "ADMIN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId").exists());
        var browser = register(credentials());
        send("sessions", credentials()).andExpect(status().isUnauthorized());
        String value = proof("VERIFY");
        confirm(browser, value)
                .andExpect(status().isNoContent())
                .andExpect(result ->
                        assertTrue(result.getResponse().getHeader("Set-Cookie").contains("Max-Age=0")));
        confirm(browser, value).andExpect(status().isUnprocessableEntity());
        register(Map.of("email", email.toUpperCase(java.util.Locale.ROOT), "password", Tokens.issue()));
        send("sessions", credentials()).andExpect(status().isCreated());
        assertFalse(password.equals(db.queryForObject(
                "select password_hash from auth_v1.account join auth_v1.auth_credential using(user_id) where email_key=?",
                String.class,
                email)));
    }

    @Test
    void onlyVerifiedRegistrationCanSetPassword() throws Exception {
        var first = register(credentials());
        String earlier = proof("VERIFY");
        var owner = Map.of("email", email.toUpperCase(java.util.Locale.ROOT), "password", Tokens.issue());
        var second = register(owner);
        String later = nextProof();
        confirm(second, earlier).andExpect(status().isUnprocessableEntity());
        confirm(first, later).andExpect(status().isUnprocessableEntity());
        send("sessions", credentials()).andExpect(status().isUnauthorized());
        confirm(second, later).andExpect(status().isNoContent());
        confirm(first, earlier).andExpect(status().isUnprocessableEntity());
        send("sessions", credentials()).andExpect(status().isUnauthorized());
        send("sessions", owner).andExpect(status().isCreated());
    }

    @Test
    void expiredRegistrationCannotActivate() throws Exception {
        var browser = register(credentials());
        String value = proof("VERIFY");
        db.update(
                "update auth_v1.pending_registration set expires_at=now() where proof_verifier=?", Tokens.hash(value));
        confirm(browser, value).andExpect(status().isUnprocessableEntity());
        send("sessions", credentials()).andExpect(status().isUnauthorized());
    }

    @Test
    void simultaneousConfirmationsActivateOnlyOnePassword() throws Exception {
        var first = register(credentials());
        String earlier = proof("VERIFY");
        var other = Map.of("email", email, "password", Tokens.issue());
        var second = register(other);
        String later = nextProof();
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var barrier = new java.util.concurrent.CyclicBarrier(2);
            var a = executor.submit(() -> {
                barrier.await();
                return confirm(first, earlier).andReturn().getResponse().getStatus();
            });
            var b = executor.submit(() -> {
                barrier.await();
                return confirm(second, later).andReturn().getResponse().getStatus();
            });
            int winner = a.get();
            assertTrue(winner == 204 || winner == 422);
            assertEquals(winner == 204 ? 422 : 204, b.get());
            send("sessions", winner == 204 ? credentials() : other).andExpect(status().isCreated());
            send("sessions", winner == 204 ? other : credentials()).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void resetOnce() throws Exception {
        active();
        var grant = accounts.login(email, password);
        send("password-resets", Map.of("email", email)).andExpect(status().isAccepted());
        var body = Map.of("proof", proof("RESET"), "newPassword", Tokens.issue());
        send("password-reset-confirmations", body).andExpect(status().isNoContent());
        send("password-reset-confirmations", body).andExpect(status().isUnprocessableEntity());
        assertThrows(AuthError.class, () -> sessions.refresh(grant.refresh()));
        send("sessions", credentials()).andExpect(status().isUnauthorized());
        accounts.login(email, body.get("newPassword"));
    }

    @Test
    void expiredProof() throws Exception {
        active();
        accounts.reset(email);
        db.update("update auth_v1.proof set expires_at=now() where verifier=?", Tokens.hash(proof("RESET")));
        send("password-reset-confirmations", Map.of("proof", proof("RESET"), "newPassword", Tokens.issue()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("INVALID_PROOF"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void resetForUnknownAddressHasSamePublicResponse() throws Exception {
        active();
        var known = send("password-resets", Map.of("email", email))
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        var unknownEmail = UUID.randomUUID() + "@example.invalid";
        send("password-resets", Map.of("email", unknownEmail))
                .andExpect(status().isAccepted())
                .andExpect(content().json(known));
        queue.deliver();
        verify(mail).send(eq(email), eq("RESET"), anyString());
        verify(mail, org.mockito.Mockito.never()).send(eq(unknownEmail), eq("RESET"), anyString());
    }

    @Test
    void rotation() throws Exception {
        active();
        var result = send("sessions", credentials())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn()
                .getResponse();
        Cookie cookie = result.getCookie("cc_refresh");
        assertTrue(cookie.getSecure() && cookie.isHttpOnly());
        var token =
                json.readTree(result.getContentAsString()).get("accessToken").asText();
        mvc.perform(post(BASE + "sessions/refresh").cookie(cookie).header("Origin", "https://evil.invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "sessions/refresh").cookie(cookie).header("Origin", ORIGIN))
                .andExpect(status().isOk());
        mvc.perform(post(BASE + "sessions/refresh").cookie(cookie).header("Origin", ORIGIN))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "sessions").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void revokeOnlyOwned() throws Exception {
        active();
        var a = accounts.login(email, password);
        var b = accounts.login(email, password);
        String bearer = "Bearer " + a.session().accessToken();
        String url = BASE + "sessions/" + b.session().sessionId();
        email = UUID.randomUUID() + "@example.invalid";
        active();
        var other = accounts.login(email, password);
        mvc.perform(delete(url)
                        .header("Authorization", "Bearer " + other.session().accessToken()))
                .andExpect(status().isNotFound());
        mvc.perform(delete(url).header("Authorization", bearer)).andExpect(status().isNoContent());
        assertThrows(AuthError.class, () -> sessions.refresh(b.refresh()));
        mvc.perform(get(BASE + "sessions")
                        .header("Authorization", "Bearer " + b.session().accessToken()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "sessions").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void sessionOwnerCannotBeOverriddenByClient() throws Exception {
        active();
        var first = accounts.login(email, password).session();
        email = UUID.randomUUID() + "@example.invalid";
        active();
        var other = accounts.login(email, password).session();
        var bearer = "Bearer " + first.accessToken();
        mvc.perform(get(BASE + "sessions")
                        .header("Authorization", bearer)
                        .header("X-User-Id", other.userId())
                        .param("userId", other.userId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(
                        jsonPath("$.items[0].sessionId").value(first.sessionId().toString()));
        mvc.perform(delete(BASE + "sessions/" + other.sessionId())
                        .header("Authorization", bearer)
                        .header("X-User-Id", other.userId())
                        .header("X-Role", "ADMIN"))
                .andExpect(status().isNotFound());
        assertEquals(
                other.userId(),
                sessions.authenticate("Bearer " + other.accessToken()).user());
    }

    private static final String PROBLEM_SECRET = UUID.randomUUID().toString();

    @org.springframework.test.context.DynamicPropertySource
    static void problemCredential(org.springframework.test.context.DynamicPropertyRegistry properties) {
        properties.add("identity.problem-secret", () -> PROBLEM_SECRET);
    }

    @Test
    void problemSeesOnlyCurrentSystemRoles() throws Exception {
        active();
        var id = accounts.login(email, password).session().userId();
        var roles = java.util.List.of("ADMIN", "CONTENT_EDITOR", "CONTENT_TESTS", "CONTENT_PUBLISH");
        for (var role : roles) {
            db.update("insert into auth_v1.account_role(user_id,system_role,granted_by) values(?,?,?)", id, role, id);
        }
        var access = accounts.login(email, password).session().accessToken();
        var basic = java.util.Base64.getEncoder()
                .encodeToString(
                        ("problem-service:" + PROBLEM_SECRET).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var grant = mvc.perform(post("/internal/v1/token")
                        .secure(true)
                        .header("Authorization", "Basic " + basic)
                        .contentType("application/x-www-form-urlencoded")
                        .param("grant_type", "client_credentials")
                        .param("scope", "session:inspect"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        var workload = "Bearer " + json.readTree(grant).get("access_token").asText();
        inspect(workload, access)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sub").value(id.toString()))
                .andExpect(jsonPath("$.roles", org.hamcrest.Matchers.containsInAnyOrder(roles.toArray(String[]::new))));
        inspect(workload, access, access).andExpect(status().isBadRequest());
        db.update("update auth_v1.account_role set revoked_at=now() where user_id=? and system_role='ADMIN'", id);
        inspect(workload, access)
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.roles").doesNotExist());
        inspect(workload, accounts.login(email, password).session().accessToken())
                .andExpect(jsonPath("$.roles", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("ADMIN"))));
    }

    @org.springframework.test.context.DynamicPropertySource
    static void delegationCredentials(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("IDENTITY_SUBMISSION_SECRET", () -> "submission-fixture-01234567890123456789");
        registry.add("IDENTITY_LEARNING_SECRET", () -> "learning-fixture-01234567890123456789");
    }

    private ResultActions internal(String path, String client, String secret, java.util.Map<String, String> params)
            throws Exception {
        var builder = post("/internal/v1/" + path)
                .secure(true)
                .header(
                        "Authorization",
                        "Basic "
                                + java.util.Base64.getEncoder()
                                        .encodeToString((client + ":" + secret)
                                                .getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .contentType("application/x-www-form-urlencoded");
        params.forEach((key, value) -> builder.param(key, value));
        return mvc.perform(builder);
    }

    @Test
    void delegationTracksSourceSessionAndRejectsEscalation() throws Exception {
        active();
        var grant = accounts.login(email, password);
        var form = new java.util.HashMap<>(java.util.Map.of(
                "grant_type",
                "urn:ietf:params:oauth:grant-type:token-exchange",
                "scope",
                "submission:admission",
                "subject_token",
                grant.session().accessToken(),
                "subject_token_type",
                "urn:ietf:params:oauth:token-type:access_token",
                "audience",
                "learning-service"));
        String caller = "submission-fixture-01234567890123456789";
        String receiver = "learning-fixture-01234567890123456789";
        var reply = internal("token", "submission-service", caller, form)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String delegated = json.readTree(reply).get("access_token").asText();
        var issued = json.readTree(internal(
                        "token",
                        "learning-service",
                        receiver,
                        java.util.Map.of("grant_type", "client_credentials", "scope", "session:inspect"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        String inspector = "Bearer " + issued.get("access_token").asText();
        inspect(inspector, delegated)
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.sub").value(grant.session().userId().toString()))
                .andExpect(jsonPath("$.act.sub").value("submission-service"))
                .andExpect(jsonPath("$.aud[0]").value("learning-service"))
                .andExpect(jsonPath("$.scope").value("submission:admission"));
        internal("token", "learning-service", receiver, form).andExpect(status().isForbidden());
        internal("token", "submission-service", "wrong", form).andExpect(status().isUnauthorized());
        form.put("audience", "problem-service");
        internal("token", "submission-service", caller, form).andExpect(status().isForbidden());
        form.put("audience", "learning-service");
        form.put("scope", "profile:create");
        internal("token", "submission-service", caller, form).andExpect(status().isForbidden());
        form.put("scope", "submission:admission");
        form.put("userId", java.util.UUID.randomUUID().toString());
        internal("token", "submission-service", caller, form).andExpect(status().isBadRequest());
        form.remove("userId");
        var otherInspector = json.readTree(internal(
                                "token",
                                "submission-service",
                                caller,
                                java.util.Map.of("grant_type", "client_credentials", "scope", "session:inspect"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("access_token")
                .asText();
        inspect("Bearer " + otherInspector, delegated)
                .andExpect(jsonPath("$.active").value(false));
        db.update(
                "insert into auth_v1.account_role(user_id,system_role,granted_by) values(?,'TEST',?)",
                grant.session().userId(),
                grant.session().userId());
        inspect(inspector, delegated).andExpect(jsonPath("$.active").value(false));
        var next = accounts.login(email, password).session();
        form.put("subject_token", next.accessToken());
        delegated = json.readTree(internal("token", "submission-service", caller, form)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("access_token")
                .asText();
        sessions.revoke("Bearer " + next.accessToken(), next.sessionId().toString());
        inspect(inspector, delegated).andExpect(jsonPath("$.active").value(false));
        internal("token", "submission-service", caller, form).andExpect(status().isUnauthorized());
        internal(
                        "token",
                        "submission-service",
                        caller,
                        java.util.Map.of("grant_type", "client_credentials", "scope", "submission:admission"))
                .andExpect(status().isForbidden());
    }

    private ResultActions inspect(String workload, String... tokens) throws Exception {
        return mvc.perform(post("/internal/v1/introspect")
                .secure(true)
                .header("Authorization", workload)
                .header("X-Roles", "ADMIN")
                .contentType("application/x-www-form-urlencoded")
                .param("token", tokens));
    }

    @Test
    void classAssignmentFixtureChangesWithoutChangingAuthSession() throws Exception {
        active();
        var session = accounts.login(email, password).session();
        String bearer = "Bearer " + session.accessToken();
        // Learning fixture only. Auth supplies the subject, never the class assignment.
        record Grant(UUID subject, String classroom, String group, String action) {}
        var own = new Grant(session.userId(), "A", "A1", "READ_OWN");
        var assistant = new Grant(session.userId(), "B", "B1", "READ_GROUP");
        var grants = new java.util.HashSet<>(java.util.List.of(own, assistant));
        java.util.function.Predicate<Grant> allowed = target -> {
            var actor = sessions.authenticate(bearer);
            assertTrue(actor.roles().isEmpty());
            return grants.contains(new Grant(actor.user(), target.classroom(), target.group(), target.action()));
        };
        assertTrue(allowed.test(own));
        assertFalse(allowed.test(new Grant(session.userId(), "A", "A1", "READ_GROUP")));
        assertTrue(allowed.test(assistant));
        assertFalse(allowed.test(new Grant(session.userId(), "B", "B2", "READ_GROUP")));
        assertFalse(allowed.test(new Grant(session.userId(), "B", "B1", "PUBLISH_GRADES")));
        grants.remove(assistant);
        assertFalse(allowed.test(assistant));
        assertTrue(allowed.test(own));
        grants.add(assistant);
        assertTrue(allowed.test(assistant));
    }

    @Test
    void lockedExpiredOrRoleChanged() throws Exception {
        active();
        var a = accounts.login(email, password);
        var id = a.session().userId();
        db.update(
                "update auth_v1.auth_session set issued_at=now()-interval '2 days',expires_at=now()-interval '1 day' where user_id=?",
                id);
        assertThrows(AuthError.class, () -> sessions.refresh(a.refresh()));
        var b = accounts.login(email, password);
        db.update("insert into auth_v1.account_role(user_id,system_role,granted_by) values(?,'TEST',?)", id, id);
        assertThrows(AuthError.class, () -> sessions.refresh(b.refresh()));
        var c = accounts.login(email, password);
        assertTrue(sessions.authenticate("Bearer " + c.session().accessToken())
                .roles()
                .contains("TEST"));
        db.update("update auth_v1.account set state='LOCKED' where user_id=?", id);
        assertThrows(AuthError.class, () -> sessions.refresh(c.refresh()));
        assertThrows(AuthError.class, () -> accounts.login(email, password));
    }

    @Test
    void accessExpiryAndRoleRemovalInvalidateAuthorization() throws Exception {
        active();
        var expired = accounts.login(email, password);
        var user = expired.session().userId();
        db.update(
                "update auth_v1.auth_session set access_until=now() where session_id=?",
                expired.session().sessionId());
        mvc.perform(get(BASE + "methods")
                        .header("Authorization", "Bearer " + expired.session().accessToken()))
                .andExpect(status().isUnauthorized());
        assertEquals(user, sessions.refresh(expired.refresh()).session().userId());
        db.update("insert into auth_v1.account_role(user_id,system_role,granted_by) values(?,'TEST',?)", user, user);
        var privileged = accounts.login(email, password);
        db.update("update auth_v1.account_role set revoked_at=now() where user_id=? and system_role='TEST'", user);
        assertThrows(AuthError.class, () -> sessions.refresh(privileged.refresh()));
        mvc.perform(get(BASE + "sessions")
                        .header(
                                "Authorization",
                                "Bearer " + privileged.session().accessToken()))
                .andExpect(status().isUnauthorized());
        var current = accounts.login(email, password);
        assertFalse(sessions.authenticate("Bearer " + current.session().accessToken())
                .roles()
                .contains("TEST"));
    }

    @Test
    void rateLimitBeforeAccountLookup() throws Exception {
        for (int i = 0; i < 100; i++) {
            mvc.perform(post(BASE + "password-resets")
                            .with(request -> {
                                request.setRemoteAddr("192.0.2.1");
                                return request;
                            })
                            .header("X-Auth-Client-IP", "192.0.2." + i)
                            .contentType("application/json")
                            .content("{}"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post(BASE + "password-resets")
                        .with(request -> {
                            request.setRemoteAddr("192.0.2.1");
                            return request;
                        })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("email", email))))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(result ->
                        assertTrue(Integer.parseInt(result.getResponse().getHeader("Retry-After")) > 0));
    }

    @Test
    void profileRecovery() throws Exception {
        while (outbox.deliverNext(ignored -> {})) {
            // Clear messages left by the other tests in this disposable database.
        }
        var browser = register(credentials());
        String request = confirm(browser, proof("VERIFY"))
                .andExpect(status().isNoContent())
                .andReturn()
                .getResponse()
                .getHeader("X-Request-ID");
        assertTrue(request != null && !request.isBlank());
        var user = accounts.login(email, password).session().userId();
        String trace = db.queryForObject(
                "select source_trace_id from auth_v1.profile_outbox where user_id=?", String.class, user);
        assertTrue(trace != null && trace.matches("[a-f0-9]{32}"));
        var profiles = new java.util.HashSet<UUID>();
        assertThrows(
                IllegalStateException.class,
                () -> outbox.deliverNext(id -> {
                    assertEquals(user, id);
                    assertEquals(request, org.slf4j.MDC.get("requestId"));
                    profiles.add(id);
                    throw new IllegalStateException("Acknowledgement lost");
                }));
        assertEquals(
                1,
                db.queryForObject(
                        "select count(*) from auth_v1.profile_outbox where user_id=? and delivered_at is null",
                        Integer.class,
                        user));
        assertEquals(
                trace,
                db.queryForObject(
                        "select source_trace_id from auth_v1.profile_outbox where user_id=?", String.class, user));
        assertTrue(outbox.deliverNext(id -> {
            assertEquals(request, org.slf4j.MDC.get("requestId"));
            assertFalse(profiles.add(id));
        }));
        assertEquals(
                0,
                db.queryForObject(
                        "select count(*) from auth_v1.profile_outbox where user_id=? and (source_trace_id is not null or request_id is not null)",
                        Integer.class,
                        user));
        assertEquals(java.util.Set.of(user), profiles);
        assertFalse(outbox.deliverNext(id -> org.junit.jupiter.api.Assertions.fail("Already delivered")));
    }

    @Test
    void rollbackAfterRevokeAndAudit() throws Exception {
        active();
        var a = accounts.login(email, password);
        String bearer = "Bearer " + a.session().accessToken();
        var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        assertThrows(
                IllegalStateException.class,
                () -> tx.execute(status -> {
                    sessions.revoke(bearer, a.session().sessionId().toString());
                    throw new IllegalStateException();
                }));
        sessions.authenticate(bearer);
        assertEquals(
                0,
                db.queryForObject(
                        "select count(*) from auth_v1.audit_event where target=? and action='REVOKE'",
                        Integer.class,
                        a.session().sessionId()));
    }

    @Test
    void oauthBrowserAndReplay() throws Exception {
        var r = mvc.perform(get(BASE + "oauth/google/authorize").param("redirect_uri", "https://evil.invalid"))
                .andExpect(status().isSeeOther())
                .andReturn()
                .getResponse();
        var url = UriComponentsBuilder.fromUriString(r.getRedirectedUrl()).build();
        assertEquals("accounts.google.com", url.getHost());
        assertFalse(r.getRedirectedUrl().contains("evil"));
        var query = url.getQueryParams();
        assertEquals("S256", query.getFirst("code_challenge_method"));
        String state = query.getFirst("state");
        var flow = r.getCookie("cc_flow");
        String path = BASE + "oauth/google/callback";
        mvc.perform(get(path).param("state", state).param("code", "test").cookie(new Cookie("cc_flow", "wrong")))
                .andExpect(status().isBadRequest());
        doReturn(new OAuthProviders.Identity(Tokens.issue(), email))
                .when(providers)
                .exchange(eq("google"), eq("test"), anyString(), eq(query.getFirst("nonce")));
        var result = mvc.perform(
                        get(path).param("state", state).param("code", "test").cookie(flow))
                .andExpect(status().isSeeOther())
                .andReturn()
                .getResponse();
        assertEquals(ORIGIN + "/", result.getRedirectedUrl());
        sessions.refresh(result.getCookie("cc_refresh").getValue());
        mvc.perform(get(path).param("state", state).param("code", "test").cookie(flow))
                .andExpect(status().isBadRequest());
    }

    @Autowired
    OAuthService flows;

    @Test
    void linkNeedsFreshLiveSession() throws Exception {
        active();
        var first = accounts.login(email, password);
        mvc.perform(post(BASE + "oauth/github/link-requests")
                        .header("Authorization", "Bearer " + first.session().accessToken()))
                .andExpect(status().isForbidden());
        var a = accounts.login(email, password, first.refresh());
        String bearer = "Bearer " + a.session().accessToken();
        var identity = new OAuthProviders.Identity(Tokens.issue(), email);
        var signin = new OAuthService.Flow("github", null, "", "", null);
        assertEquals(409, assertThrows(AuthError.class, () -> flows.finish(signin, identity)).status);
        var method = db.queryForObject(
                "select identity_id from auth_v1.auth_identity where user_id=?",
                UUID.class,
                a.session().userId());
        mvc.perform(delete(BASE + "methods/" + method).header("Authorization", bearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_LOGIN_METHOD"));
        var start = flows.start("github", bearer, true, null);
        var q = UriComponentsBuilder.fromUri(start.url()).build().getQueryParams();
        var flow = flows.consume("github", q.getFirst("state"), start.browser());
        assertEquals(Tokens.hash(flow.verifier()), q.getFirst("code_challenge"));
        db.update(
                "update auth_v1.auth_session set reauthenticated_at=now()-interval '10 minutes' where session_id=?",
                a.session().sessionId());
        assertEquals(403, assertThrows(AuthError.class, () -> flows.start("github", bearer, true, null)).status);
        sessions.revoke(bearer, a.session().sessionId().toString());
        assertThrows(AuthError.class, () -> flows.finish(flow, identity));
        var b = accounts.login(email, password, first.refresh());
        flows.finish(new OAuthService.Flow("github", b.session().sessionId(), "", "", null), identity);
        assertEquals(
                a.session().userId(), flows.finish(signin, identity).session().userId());
    }

    @Test
    void githubLinkSignInAndUnlinkThroughHttp() throws Exception {
        active();
        var original = accounts.login(email, password);
        var user = original.session().userId();
        var fresh = accounts.login(email, password, original.refresh());
        String bearer = "Bearer " + fresh.session().accessToken();
        var link = mvc.perform(post(BASE + "oauth/github/link-requests").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        var linkUrl = UriComponentsBuilder.fromUriString(json.readTree(link.getContentAsString())
                        .get("authorizationUrl")
                        .asText())
                .build();
        assertEquals("github.com", linkUrl.getHost());
        assertEquals("S256", linkUrl.getQueryParams().getFirst("code_challenge_method"));
        String challenge = linkUrl.getQueryParams().getFirst("code_challenge");
        var identity = new OAuthProviders.Identity(Tokens.issue(), email);
        doReturn(identity)
                .when(providers)
                .exchange(
                        eq("github"),
                        eq("link-code"),
                        argThat(value -> Tokens.hash(value).equals(challenge)),
                        anyString());
        var callback = mvc.perform(get(BASE + "oauth/github/callback")
                        .param("state", linkUrl.getQueryParams().getFirst("state"))
                        .param("code", "link-code")
                        .cookie(link.getCookie("cc_flow")))
                .andExpect(status().isSeeOther())
                .andReturn()
                .getResponse();
        assertEquals(ORIGIN + "/", callback.getRedirectedUrl());
        assertEquals(null, callback.getCookie("cc_refresh"));

        var methods = mvc.perform(get(BASE + "methods").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andReturn()
                .getResponse();
        String github = null;
        for (var method : json.readTree(methods.getContentAsString()).get("items")) {
            if ("GITHUB".equals(method.get("provider").asText())) {
                github = method.get("methodId").asText();
            }
        }
        org.junit.jupiter.api.Assertions.assertNotNull(github);
        mvc.perform(get(BASE + "methods").header("Authorization", bearer).param("limit", "101"))
                .andExpect(status().isBadRequest());

        var authorize = mvc.perform(get(BASE + "oauth/github/authorize"))
                .andExpect(status().isSeeOther())
                .andReturn()
                .getResponse();
        var state = UriComponentsBuilder.fromUriString(authorize.getRedirectedUrl())
                .build()
                .getQueryParams()
                .getFirst("state");
        doReturn(identity).when(providers).exchange(eq("github"), eq("signin-code"), anyString(), anyString());
        var signedIn = mvc.perform(get(BASE + "oauth/github/callback")
                        .param("state", state)
                        .param("code", "signin-code")
                        .cookie(authorize.getCookie("cc_flow")))
                .andExpect(status().isSeeOther())
                .andReturn()
                .getResponse();
        var oauth = sessions.refresh(signedIn.getCookie("cc_refresh").getValue());
        assertEquals(user, oauth.session().userId());

        mvc.perform(delete(BASE + "methods/" + github).header("Authorization", bearer))
                .andExpect(status().isNoContent());
        assertThrows(AuthError.class, () -> sessions.refresh(oauth.refresh()));
        var after = accounts.login(email, password);
        mvc.perform(get(BASE + "methods")
                        .header("Authorization", "Bearer " + after.session().accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].provider").value("EMAIL"));
    }

    @Test
    void oldRoutesAreClosedAndHealthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        for (String route : java.util.List.of("login", "register", "refresh")) {
            mvc.perform(post("/auth/" + route)).andExpect(status().isForbidden());
        }
        mvc.perform(get(BASE + "sessions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }
}
