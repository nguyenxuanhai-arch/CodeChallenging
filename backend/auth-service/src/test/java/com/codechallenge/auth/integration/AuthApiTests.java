package com.codechallenge.auth.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

    void active() throws Exception {
        send("registrations", credentials())
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
        send("email-verifications", Map.of("proof", proof("VERIFY"))).andExpect(status().isNoContent());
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
                        "select count(*) from auth_v1.mail_queue join auth_v1.account using(user_id) where email_key=?",
                        Integer.class,
                        email));
        db.update(
                "update auth_v1.mail_queue set ready_at=now() where user_id=(select user_id from auth_v1.account where email_key=?)",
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
    void registration() throws Exception {
        send("registrations", Map.of("email", email, "password", password, "role", "ADMIN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId").exists());
        send("registrations", credentials()).andExpect(status().isAccepted());
        send("registrations", Map.of("email", email.toUpperCase(java.util.Locale.ROOT), "password", password))
                .andExpect(status().isAccepted());
        send("sessions", credentials()).andExpect(status().isUnauthorized());
        var body = Map.of("proof", proof("VERIFY"));
        send("email-verifications", body).andExpect(status().isNoContent());
        send("email-verifications", body).andExpect(status().isUnprocessableEntity());
        assertFalse(password.equals(db.queryForObject(
                "select password_hash from auth_v1.account join auth_v1.auth_credential using(user_id) where email_key=?",
                String.class,
                email)));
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
                .andExpect(status().isUnprocessableEntity());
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
    void profileRecovery() throws Exception {
        active();
        var seen = new java.util.HashSet<UUID>();
        assertThrows(
                IllegalStateException.class,
                () -> outbox.deliverNext(id -> {
                    seen.add(id);
                    throw new IllegalStateException();
                }));
        assertTrue(outbox.deliverNext(id -> assertTrue(seen.contains(id))));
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
