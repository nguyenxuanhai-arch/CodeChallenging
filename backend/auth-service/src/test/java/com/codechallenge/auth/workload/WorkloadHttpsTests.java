package com.codechallenge.auth.workload;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.ssl.enabled=true", "server.address=127.0.0.1", "server.ssl.key-store-type=PKCS12"})
class WorkloadHttpsTests {
    private static final String SUBMISSION = UUID.randomUUID().toString();
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String PROBLEM = UUID.randomUUID().toString();
    private static final String LEARNING = UUID.randomUUID().toString();
    private static final String WORKER = UUID.randomUUID().toString();
    private static final String SECOND = UUID.randomUUID().toString();
    private static HttpClient client;

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws Exception {
        Path dir = Files.createTempDirectory("auth-https-");
        Path store = dir.resolve("local.p12");
        dir.toFile().deleteOnExit();
        store.toFile().deleteOnExit();
        String tool = System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
        var builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", tool).toString(),
                "-genkeypair",
                "-alias",
                "local",
                "-keyalg",
                "RSA",
                "-keystore",
                store.toString(),
                "-storetype",
                "PKCS12",
                "-storepass:env",
                "TEST_STORE_PASSWORD",
                "-dname",
                "CN=localhost",
                "-ext",
                "SAN=ip:127.0.0.1",
                "-validity",
                "1");
        builder.environment().put("TEST_STORE_PASSWORD", PASSWORD);
        assertEquals(0, builder.start().waitFor());
        properties.add("server.ssl.key-store", () -> store.toUri().toString());
        properties.add("server.ssl.key-store-password", () -> PASSWORD);
        properties.add("identity.problem-secret", () -> PROBLEM);
        properties.add("IDENTITY_LEARNING_SECRET", () -> LEARNING);
        properties.add("IDENTITY_SUBMISSION_SECRET", () -> SUBMISSION);
        properties.add("identity.judging-workers", () -> "worker-01:" + WORKER + ",worker-02:" + SECOND);
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(KeyStore.getInstance(store.toFile(), PASSWORD.toCharArray()));
        var tls = SSLContext.getInstance("TLS");
        tls.init(null, trust.getTrustManagers(), null);
        client = HttpClient.newBuilder()
                .sslContext(tls)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.jdbc.core.JdbcTemplate database;

    @org.springframework.beans.factory.annotation.Autowired
    com.codechallenge.auth.session.application.SessionService sessions;

    @org.junit.jupiter.api.Test
    void exchangesAndRevalidatesOverHttps() throws Exception {
        UUID user = UUID.randomUUID();
        database.update("insert into auth_v1.account(user_id,state) values(?,'ACTIVE')", user);
        var source = sessions.create(user).session();
        String basic = Base64.getEncoder()
                .encodeToString(("submission-service:" + SUBMISSION).getBytes(StandardCharsets.UTF_8));
        String form = "grant_type=urn:ietf:params:oauth:grant-type:token-exchange"
                + "&scope=submission:admission&audience=learning-service"
                + "&subject_token_type=urn:ietf:params:oauth:token-type:access_token"
                + "&subject_token=" + source.accessToken();
        var response = client.send(
                request("token")
                        .header("Authorization", "Basic " + basic)
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        String delegated =
                new ObjectMapper().readTree(response.body()).get("access_token").asText();
        String inspector = token("learning-service", LEARNING, "session:inspect", 200);
        for (boolean active : java.util.List.of(true, false)) {
            if (!active)
                sessions.revoke(
                        "Bearer " + source.accessToken(), source.sessionId().toString());
            var result = client.send(
                    request("introspect")
                            .header("Authorization", "Bearer " + inspector)
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString("token=" + delegated))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, result.statusCode());
            var json = new ObjectMapper().readTree(result.body());
            assertEquals(active, json.get("active").asBoolean());
            if (active) assertEquals(user.toString(), json.get("sub").asText());
        }
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("https://127.0.0.1:" + port + "/internal/v1/" + path))
                .timeout(Duration.ofSeconds(10));
    }

    private String token(String id, String password, String scope, int expected) throws Exception {
        String basic = Base64.getEncoder().encodeToString((id + ":" + password).getBytes(StandardCharsets.UTF_8));
        var response = client.send(
                request("token")
                        .header("Authorization", "Basic " + basic)
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials&scope=" + scope))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, response.statusCode());
        assertFalse(response.body().contains(password) || response.body().contains(basic));
        var body = new ObjectMapper().readTree(response.body());
        if (expected != 200) {
            assertFalse(body.has("access_token"));
            return null;
        }
        assertEquals(60, body.path("expires_in").asInt());
        assertEquals("Bearer", body.path("token_type").asText());
        return body.path("access_token").asText();
    }

    private Jwt verify(String id, String secret, String scope, String audience, String subject) throws Exception {
        var response = client.send(request("jwks").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        var key = JWKSet.parse(response.body()).getKeys().getFirst();
        assertFalse(key.isPrivate());
        var decoder =
                NimbusJwtDecoder.withPublicKey(key.toRSAKey().toRSAPublicKey()).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer("auth-service"));
        var jwt = decoder.decode(token(id, secret, scope, 200));
        assertEquals(key.getKeyID(), jwt.getHeaders().get("kid"));
        assertEquals(subject, jwt.getSubject());
        assertEquals(List.of(audience), jwt.getAudience());
        assertEquals(scope, jwt.getClaimAsString("scope"));
        assertEquals(jwt.getIssuedAt().plusSeconds(60), jwt.getExpiresAt());
        return jwt;
    }

    @Test
    void bindsAudienceAndWorkerToRegisteredClient() throws Exception {
        verify("problem-service", PROBLEM, "session:inspect", "auth-service", "problem-service");
        verify("problem-service", PROBLEM, "lease:inspect", "submission-service", "problem-service");
        verify("problem-service", PROBLEM, "test-suite:verify", "judging-service", "problem-service");
        var first = verify("judging-worker-01", WORKER, "test-suite:read", "problem-service", "judging-service");
        assertEquals("worker-01", first.getClaimAsString("workerId"));
        assertEquals("judging-worker-01", first.getClaimAsString("client_id"));
        var second = verify("judging-worker-02", SECOND, "test-suite:read", "problem-service", "judging-service");
        assertEquals("worker-02", second.getClaimAsString("workerId"));
    }

    @Test
    void classroomEligibilityRequiresTheLearningAccountScopeOverHttps() throws Exception {
        String path = "accounts/" + UUID.randomUUID() + "/classroom-eligibility";
        var denied = client.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, denied.statusCode());
        var wrong = token("learning-service", LEARNING, "session:inspect", 200);
        var wrongScope = client.send(
                request(path).header("Authorization", "Bearer " + wrong).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(401, wrongScope.statusCode());
        var right = token("learning-service", LEARNING, "classroom:account:inspect", 200);
        var eligible = client.send(
                request(path).header("Authorization", "Bearer " + right).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, eligible.statusCode());
        assertFalse(new ObjectMapper().readTree(eligible.body()).path("active").asBoolean());
    }

    @Test
    void rejectsImpersonationAndPrivilegeEscalation() throws Exception {
        token("judging-worker-01", SECOND, "test-suite:read", 401);
        token("judging-worker-03", WORKER, "test-suite:read", 401);
        token("problem-service", PROBLEM, "test-suite:read", 403);
        token("judging-worker-01", WORKER, "lease:inspect", 403);
        token("judging-worker-01", WORKER, "session:inspect", 403);
        token("judging-worker-01", WORKER, "test-suite:read&workerId=worker-02", 400);
        token("problem-service", PROBLEM, "lease:inspect&audience=problem-service", 400);
        token("problem-service", PROBLEM, "lease:inspect&scope=session:inspect", 400);
    }
}
