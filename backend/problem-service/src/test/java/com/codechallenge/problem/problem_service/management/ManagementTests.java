package com.codechallenge.problem.problem_service.management;

import static com.codechallenge.problem.problem_service.management.ManagementInput.JSON;
import static com.codechallenge.problem.problem_service.management.ManagementInput.draft;
import static com.codechallenge.problem.problem_service.management.ManagementInput.parse;
import static com.codechallenge.problem.problem_service.management.ManagementInput.suite;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.codechallenge.problem.problem_service.catalog.CatalogIdentity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(
        named = "SPRING_DATASOURCE_URL",
        matches = "jdbc:postgresql://(localhost|127[.]0[.]0[.]1):[0-9]+/(problem_test|service_test)")
class ManagementTests {
    static JdbcTemplate db;
    static TransactionTemplate tx;
    final CatalogIdentity identity = mock(CatalogIdentity.class);
    final JudgingClient judge = mock(JudgingClient.class);
    final UUID user = UUID.randomUUID();
    ManagementService service;
    String p, v, tag;
    final ObjectNode draft = parse(
            """
        {"title":"Example","difficulty":"EASY","statement":"Add","inputSpec":"Two","outputSpec":"Sum","constraints":"Small",
        "languages":["JAVA"],"topics":[],"tags":[],"memoryLimitBytes":268435456,"timeLimitMs":1000,"referenceSolutionRef":"fake-reference"}
        """);
    final ObjectNode tests = parse(
            """
        {"reason":"initial","cases":[{"input":"1 2","expectedOutput":"3","visibility":"SAMPLE","mandatory":true},
        {"input":"4 5","expectedOutput":"9","visibility":"HIDDEN","mandatory":true}]}
        """);
    final ObjectNode change = parse("{\"reason\":\"reviewed\"}");

    private static String schemaName() {
        return "management_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static DriverManagerDataSource dataSource(String schema) {
        return new DriverManagerDataSource(
                System.getenv("SPRING_DATASOURCE_URL") + "?currentSchema=" + schema,
                System.getenv().getOrDefault("SPRING_DATASOURCE_USERNAME", System.getenv("DB_USERNAME")),
                System.getenv().getOrDefault("SPRING_DATASOURCE_PASSWORD", System.getenv("DB_PASSWORD")));
    }

    @BeforeAll
    static void setup() {
        var schema = schemaName();
        var source = dataSource(schema);
        Flyway.configure().dataSource(source).schemas(schema).target("2").load().migrate();
        db = new JdbcTemplate(source);
        db.update("INSERT INTO problem(problem_id,slug,visibility,state) VALUES ('old','old','PUBLIC','DRAFT')");
        db.update(
                """
            INSERT INTO problem_version(problem_version_id,problem_id,version_no,title,difficulty,statement,input_spec,
            output_spec,constraints_text,languages,time_limit_ms,memory_limit_mib,edited_by,change_reason,published_at)
            VALUES ('legacy','old',1,'Legacy','EASY','Text','input','output','limits',ARRAY['JAVA'],1000,256,gen_random_uuid(),'old',now())
            """);
        db.update("UPDATE problem SET state='PUBLISHED',current_version_id='legacy' WHERE problem_id='old'");
        var flyway = Flyway.configure().dataSource(source).schemas(schema).load();
        assertEquals(2, flyway.migrate().migrationsExecuted);
        assertEquals(0, flyway.migrate().migrationsExecuted);
        assertEquals("old", db.queryForObject("SELECT slug FROM problem WHERE problem_id='old'", String.class));
        assertEquals(
                "PUBLISHED",
                db.queryForObject("SELECT state FROM version_control WHERE problem_version_id='legacy'", String.class));
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    private JdbcTemplate legacyCatalog(String schema, DriverManagerDataSource source) {
        Flyway.configure().dataSource(source).schemas(schema).target("2").load().migrate();
        var legacy = new JdbcTemplate(source);
        legacy.update(
                """
                INSERT INTO problem(problem_id,slug,visibility,state)
                VALUES ('a','a','PUBLIC','DRAFT'), ('b','b','PRIVATE','DRAFT')
                """);
        legacy.update(
                """
                INSERT INTO problem_version(problem_version_id,problem_id,version_no,title,difficulty,statement,
                    input_spec,output_spec,constraints_text,languages,time_limit_ms,memory_limit_mib,
                    edited_by,change_reason,published_at)
                SELECT id,p,n,id,'EASY','text-' || id,'in','out','limits',ARRAY['JAVA'],1000,256,
                    gen_random_uuid(),'legacy',CASE WHEN id='a1' THEN now() END
                FROM (VALUES ('a1','a',1),('a3','a',3),('a2','a',2),('b1','b',1)) AS versions(id,p,n)
                """);
        legacy.update("UPDATE problem SET state='PUBLISHED',current_version_id='a1' WHERE problem_id='a'");
        legacy.update("INSERT INTO topic VALUES ('topic','Topic')");
        legacy.update("INSERT INTO tag VALUES ('tag','Tag')");
        legacy.update("INSERT INTO problem_version_topic VALUES ('a2','topic')");
        legacy.update("INSERT INTO problem_version_tag VALUES ('a2','tag')");
        legacy.update("INSERT INTO public_example VALUES ('a2',1,'example','in','out')");
        legacy.update("INSERT INTO public_example VALUES ('a3',1,'old','one','x'),('a3',2,'old','two','y')");
        return legacy;
    }

    private JdbcTemplate migratedDraft() {
        String schema = schemaName();
        var source = dataSource(schema);
        var legacy = legacyCatalog(schema, source);
        Flyway.configure().dataSource(source).schemas(schema).load().migrate();
        legacy.update("INSERT INTO problem_editor VALUES ('a',?,true,true)", user);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        service = new ManagementService(
                legacy, transaction, new VersionStore(legacy), new SuiteStore(legacy), identity, judge);
        p = "a";
        v = "a3";
        tag = service.read(headers(), "version", p, v, null).etag();
        return legacy;
    }

    private void assertArchivedExample(JdbcTemplate legacy) {
        assertEquals(
                "in",
                legacy.queryForObject("SELECT input FROM public_example WHERE problem_version_id='a2'", String.class));
    }

    @Test
    void legacyDraftDeleteRemovesOnlyItsExamples() throws Exception {
        var legacy = migratedDraft();
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                        new ManagementController(service))
                .build();
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                                "/api/v1/admin/problems/{p}/versions/{v}", p, v)
                        .headers(headers()))
                .andReturn()
                .getResponse();
        assertEquals(204, response.getStatus());
        assertEquals(
                0,
                legacy.queryForObject(
                        "SELECT count(*) FROM problem_version WHERE problem_version_id='a3'", Integer.class));
        assertArchivedExample(legacy);
    }

    @Test
    void legacyDraftPublishReplacesAllExamplesWithVerifiedSamples() {
        var legacy = migratedDraft();
        write("patch", null, draft);
        String suite = prepare();
        assertEquals("PUBLISHED", write("publish", null, change).get("state").asText());
        assertEquals(
                List.of(suite + ":1:1 2:3"),
                legacy.queryForList(
                        "SELECT test_suite_version_id || ':' || ordinal || ':' || input || ':' || output FROM public_example WHERE problem_version_id='a3'",
                        String.class));
        assertArchivedExample(legacy);
    }

    @Test
    void upgradeKeepsOnlyNewestDraftPerProblemAndPreservesLegacyVersions() {
        var schema = schemaName();
        var source = dataSource(schema);
        var legacy = legacyCatalog(schema, source);
        String links =
                """
                SELECT topic_id,tag_id,ordinal,test_suite_version_id,input,output FROM problem_version_topic
                JOIN problem_version_tag USING (problem_version_id)
                JOIN public_example USING (problem_version_id) WHERE problem_version_id='a2'
                """;
        var linked = legacy.queryForMap(links);
        String snapshot = "SELECT to_jsonb(v)::text FROM problem_version v ORDER BY problem_version_id";
        var before = legacy.queryForList(snapshot, String.class);
        var flyway = Flyway.configure().dataSource(source).schemas(schema).load();
        // Fail V3 after staging, then retry on the same schema.
        legacy.execute("CREATE TABLE comparator_version (id int)");
        assertThrows(FlywayException.class, flyway::migrate);
        assertEquals(before, legacy.queryForList(snapshot, String.class));
        assertEquals(linked, legacy.queryForMap(links));
        legacy.execute("DROP TABLE comparator_version");
        assertEquals(2, flyway.migrate().migrationsExecuted);
        assertEquals(0, flyway.migrate().migrationsExecuted);
        assertEquals(before, legacy.queryForList(snapshot, String.class));
        assertEquals(linked, legacy.queryForMap(links));
        assertEquals(
                "a1",
                legacy.queryForObject("SELECT current_version_id FROM problem WHERE problem_id='a'", String.class));
        assertEquals(
                List.of("a1:PUBLISHED", "a2:ARCHIVED", "a3:DRAFT", "b1:DRAFT"),
                legacy.queryForList(
                        "SELECT problem_version_id || ':' || state FROM version_control ORDER BY problem_version_id",
                        String.class));
    }

    HttpHeaders headers() {
        var h = new HttpHeaders();
        h.set("Idempotency-Key", UUID.randomUUID().toString());
        if (tag != null) h.set("If-Match", tag);
        return h;
    }

    @BeforeEach
    void create() {
        when(identity.inspect(any()))
                .thenReturn(new CatalogIdentity.Inspection(
                        true, user, List.of("ADMIN", "CONTENT_EDITOR", "CONTENT_TESTS", "CONTENT_PUBLISH")));
        when(judge.verify(any())).thenReturn(new JudgingClient.Verification("verified-test", "runtime-1"));
        when(judge.worker(any())).thenReturn("worker");
        when(judge.lease(any(), org.mockito.ArgumentMatchers.anyLong(), any(), any()))
                .thenAnswer(call -> {
                    SuiteStore.Suite s = call.getArgument(2);
                    return new AttemptLease(
                            "run",
                            call.getArgument(0),
                            "worker",
                            "receipt",
                            s.version(),
                            s.id(),
                            "runtime",
                            1,
                            java.time.Instant.now().plusSeconds(90),
                            "JAVA",
                            1000,
                            268435456,
                            "SUBMISSION_SERVER");
                });
        service = new ManagementService(db, tx, new VersionStore(db), new SuiteStore(db), identity, judge);
        var reply = service.write(headers(), "create", null, null, null, draft);
        tag = reply.etag();
        p = reply.body().get("problemId").asText();
        v = reply.body().get("problemVersionId").asText();
    }

    JsonNode write(String op, String s, ObjectNode data) {
        var reply = service.write(headers(), op, p, v, s, data);
        if (reply.etag() != null) tag = reply.etag();
        return reply.body();
    }

    String prepare() {
        String suite =
                write("createSuite", null, tests).get("testSuiteVersionId").asText();
        write("verify", suite, change);
        write("activate", suite, change);
        return suite;
    }

    @Test
    void lifecycle() {
        String first = prepare();
        assertEquals("PUBLISHED", write("publish", null, change).get("state").asText());
        assertEquals(
                List.of("1 2"),
                db.queryForList("SELECT input FROM public_example WHERE problem_version_id=?", String.class, v));
        ((ObjectNode) tests.at("/cases/1")).put("input", "5 4");
        String second = prepare();
        assertNotEquals(first, second);
        assertEquals(
                "4 5",
                service.runner(headers(), first, "a", 1).at("/cases/1/input").asText());
        assertEquals(
                "5 4",
                service.runner(headers(), second, "b", 1).at("/cases/1/input").asText());
        assertThrows(
                org.springframework.dao.DataAccessException.class,
                () -> db.update("DELETE FROM test_case WHERE test_suite_version_id=?", first));
        assertEquals(
                "HIDDEN",
                write("visibility", null, change.deepCopy().put("state", "HIDDEN"))
                        .get("state")
                        .asText());
        write("restore", null, change);
        write("visibility", null, change.deepCopy().put("state", "ARCHIVED"));
        assertThrows(ManagementError.class, () -> write("restore", null, change));
        assertEquals(
                409,
                assertThrows(
                                ManagementError.class,
                                () -> service.write(
                                        headers(), "newVersion", p, null, null, draft.put("reason", "revive")))
                        .status);
    }

    @Test
    void staleVerification() {
        prepare();
        var old = headers();
        write("patch", null, draft.put("title", "Updated"));
        assertEquals(
                412, assertThrows(ManagementError.class, () -> service.write(old, "patch", p, v, null, draft)).status);
        assertEquals(422, assertThrows(ManagementError.class, () -> write("publish", null, change)).status);
        assertEquals(
                "Updated",
                service.read(headers(), "content", p, v, null)
                        .body()
                        .get("title")
                        .asText());
    }

    @Test
    void replayAndPermissions() {
        var h = headers();
        var one = service.write(h, "createSuite", p, v, null, tests);
        assertEquals(
                one.body(), service.write(h, "createSuite", p, v, null, tests).body());
        assertEquals(
                409,
                assertThrows(
                                ManagementError.class,
                                () -> service.write(h, "createSuite", p, v, null, tests.put("reason", "changed")))
                        .status);
        db.update("UPDATE problem_editor SET manage_tests=false WHERE problem_id=?", p);
        assertEquals(
                403,
                assertThrows(ManagementError.class, () -> service.write(h, "createSuite", p, v, null, tests)).status);
        when(identity.inspect(any())).thenReturn(new CatalogIdentity.Inspection(true, user, List.of("TEACHER")));
        assertEquals(
                403, assertThrows(ManagementError.class, () -> service.read(headers(), "version", p, v, null)).status);
    }

    @Test
    void rollbackAndDelete() {
        draft.withArray("topics").add("missing");
        assertThrows(ManagementError.class, () -> write("patch", null, draft.put("title", "Bad")));
        assertEquals(
                "Example",
                service.read(headers(), "content", p, v, null)
                        .body()
                        .get("title")
                        .asText());
        write("createSuite", null, tests);
        write("delete", null, change);
        assertEquals(0, db.queryForObject("SELECT count(*) FROM problem WHERE problem_id=?", Integer.class, p));
        assertThrows(ManagementError.class, () -> service.read(headers(), "version", p, v, null));
    }

    @Test
    void unverifiedAndDenied() {
        String s = write("createSuite", null, tests).get("testSuiteVersionId").asText();
        when(judge.verify(any())).thenThrow(ManagementError.unavailable());
        assertEquals(503, assertThrows(ManagementError.class, () -> write("verify", s, change)).status);
        assertThrows(ManagementError.class, () -> write("activate", s, change));
        assertThrows(ManagementError.class, () -> service.runner(headers(), s, "a", 1));
        assertThrows(ManagementError.class, () -> write("publish", null, change));
    }

    @Test
    void adminHttp() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                        new ManagementController(service))
                .build();
        String path = "/api/v1/admin/problems/" + p + "/versions/" + v;
        var result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path))
                .andReturn()
                .getResponse();
        assertEquals(200, result.getStatus());
        assertEquals(tag, result.getHeader("ETag"));
        assertFalse(result.getContentAsString().contains("referenceSolutionRef"));
        var invalid = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(path)
                        .contentType("application/json")
                        .content(draft.toString()))
                .andReturn()
                .getResponse();
        assertEquals(428, invalid.getStatus());
        assertFalse(invalid.getContentAsString().contains("fake-reference"));
        var created = mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path + "/test-suites")
                                .headers(headers())
                                .contentType("application/json")
                                .content(tests.toString()))
                .andReturn()
                .getResponse();
        assertEquals(201, created.getStatus());
        assertTrue(created.getHeader("Location").startsWith("/api/v1/admin/test-suites/"));
        assertTrue(created.getHeader("Cache-Control").contains("no-store"));
    }

    @Test
    void resourceScopeAndRevision() {
        var old = headers();
        write("patch", null, draft.put("title", "New title"));
        assertThrows(ManagementError.class, () -> service.write(old, "patch", p, v, null, draft));
        when(identity.inspect(any()))
                .thenReturn(new CatalogIdentity.Inspection(
                        true,
                        UUID.randomUUID(),
                        List.of("ADMIN", "CONTENT_EDITOR", "CONTENT_TESTS", "CONTENT_PUBLISH")));
        assertEquals(
                403, assertThrows(ManagementError.class, () -> service.read(headers(), "content", p, v, null)).status);
    }

    @Test
    void caseOrderAndSampleFreeze() {
        String first = prepare();
        write("publish", null, change);
        var cases = tests.withArray("cases");
        cases.insert(0, cases.remove(1));
        cases.addObject()
                .put("input", "0 0")
                .put("expectedOutput", "0")
                .put("visibility", "HIDDEN")
                .put("mandatory", true);
        String next = prepare();
        assertEquals(
                "4 5",
                service.read(headers(), "suite", null, null, next)
                        .body()
                        .at("/cases/0/input")
                        .asText());
        assertEquals(2, service.runner(headers(), first, "a", 1).path("cases").size());
        cases.remove(2);
        ((ObjectNode) cases.get(1)).put("input", "2 1");
        assertEquals(
                "NEW_PROBLEM_VERSION_REQUIRED",
                assertThrows(ManagementError.class, this::prepare).getMessage());
        assertEquals(
                next,
                service.read(headers(), "version", p, v, null)
                        .body()
                        .get("testSuiteVersionId")
                        .asText());
    }

    @Test
    void leaseClientRejectsStaleAndWrongIdentities() {
        var builder = org.springframework.web.client.RestClient.builder();
        var mockServer = org.springframework.test.web.client.MockRestServiceServer.bindTo(builder)
                .build();
        String token = UUID.randomUUID().toString();
        var peer = mock(PeerIdentity.class);
        when(peer.token("lease:inspect")).thenReturn(token);
        var client = new JudgingClient(builder.build(), peer);
        var decoder = mock(org.springframework.security.oauth2.jwt.JwtDecoder.class);
        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject("judging-service")
                .audience(List.of("problem-service"))
                .claim("workerId", "worker")
                .claim("scope", "test-suite:read")
                .expiresAt(java.time.Instant.now().plusSeconds(60))
                .build();
        when(decoder.decode(token)).thenReturn(jwt);
        var realIdentity = new PeerIdentity(builder.build(), decoder, token);
        assertThrows(ManagementError.class, () -> realIdentity.worker(headers()));
        var auth = headers();
        auth.setBearerAuth(token);
        assertEquals("worker", realIdentity.worker(auth));
        assertThrows(ManagementError.class, () -> realIdentity.submission(auth));
        for (String audience : List.of("auth-service", "problem-service")) {
            var submission = org.springframework.security.oauth2.jwt.Jwt.withTokenValue(token)
                    .header("alg", "RS256")
                    .subject("submission-service")
                    .audience(List.of(audience))
                    .claim("scope", "submission:config")
                    .expiresAt(java.time.Instant.now().plusSeconds(60))
                    .build();
            when(decoder.decode(token)).thenReturn(submission);
            if (audience.equals("problem-service")) realIdentity.submission(auth);
            else assertThrows(ManagementError.class, () -> realIdentity.submission(auth));
            assertThrows(ManagementError.class, () -> realIdentity.worker(auth));
        }
        when(decoder.decode(token)).thenReturn(jwt);
        var s = new SuiteStore.Suite("set", p, v, 1, "PUBLISHED", 1, UUID.randomUUID());
        var lease = JSON.createObjectNode()
                .put("workerId", "worker")
                .put("judgingRunId", "run")
                .put("receiptId", "receipt")
                .put("runtimeVersionId", "runtime")
                .put("language", "JAVA")
                .put("memoryLimitBytes", 268435456)
                .put("timeLimitMs", 1000)
                .put("validUntilClockSource", "SUBMISSION_SERVER")
                .put("testSuiteVersionId", "set")
                .put("problemVersionId", v)
                .put("attemptId", "a")
                .put("leaseGeneration", 2)
                .put("expiresAt", java.time.Instant.now().plusSeconds(60).toString());
        for (String name : List.of(
                "judgingRunId",
                "receiptId",
                "runtimeVersionId",
                "timeLimitMs",
                "memoryLimitBytes",
                "language",
                "workerId",
                "attemptId",
                "testSuiteVersionId",
                "problemVersionId",
                "expiresAt",
                "leaseGeneration",
                "validUntilClockSource")) {
            var incomplete = lease.deepCopy();
            incomplete.remove(name);
            assertEquals(503, assertThrows(ManagementError.class, () -> AttemptLease.decode(incomplete)).status);
        }
        assertThrows(
                ManagementError.class,
                () -> AttemptLease.decode(
                        lease.deepCopy().put("leaseGeneration", java.math.BigInteger.ONE.shiftLeft(64))));
        assertThrows(
                ManagementError.class,
                () -> AttemptLease.decode(lease.deepCopy().put("language", "OTHER")));
        assertThrows(
                ManagementError.class,
                () -> AttemptLease.decode(lease.deepCopy().put("timeLimitMs", 0)));
        for (String field : List.of(
                "ok",
                "workerId",
                "expiresAt",
                "problemVersionId",
                "attemptId",
                "testSuiteVersionId",
                "leaseGeneration")) {
            var response = lease.deepCopy();
            if (field.equals("expiresAt")) response.put(field, "2000-01-01T00:00:00Z");
            else if (field.equals("leaseGeneration")) response.put(field, 3);
            else if (!field.equals("ok")) response.put(field, "wrong");
            mockServer
                    .expect(
                            org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo(
                                    "https://submission-service/internal/v1/submission/judging-attempts/a/lease?leaseGeneration=2&workerId=worker&testSuiteVersionId=set"))
                    .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess(
                            response.toString(), org.springframework.http.MediaType.APPLICATION_JSON));
        }
        client.lease("a", 2, s, "worker");
        for (int i = 0; i < 6; i++)
            assertEquals(409, assertThrows(ManagementError.class, () -> client.lease("a", 2, s, "worker")).status);
        mockServer.verify();
    }

    @Test
    void verifyReferenceResultIsBoundToSuite() {
        var builder = org.springframework.web.client.RestClient.builder();
        var server = org.springframework.test.web.client.MockRestServiceServer.bindTo(builder)
                .build();
        var peer = mock(PeerIdentity.class);
        when(peer.token("test-suite:verify")).thenReturn(UUID.randomUUID().toString());
        var client = new JudgingClient(builder.build(), peer);
        var data = JSON.createObjectNode()
                .put("testSuiteVersionId", "s")
                .put("problemVersionId", v)
                .put("referenceSolutionRef", "ref")
                .put("contentRevision", 1);
        var response = data.deepCopy()
                .put("verified", true)
                .put("verificationRef", "verification-id")
                .put("runtimeVersionId", "runtime-1");
        for (var item : List.of(
                response,
                response.deepCopy().put("testSuiteVersionId", "another"),
                response.deepCopy().put("verified", false))) {
            server.expect(org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo(
                            "https://judging-service/internal/v1/judging/test-suite-verifications"))
                    .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess(
                            item.toString(), org.springframework.http.MediaType.APPLICATION_JSON));
        }
        assertEquals("verification-id", client.verify(data).reference());
        assertEquals(503, assertThrows(ManagementError.class, () -> client.verify(data)).status);
        assertEquals(422, assertThrows(ManagementError.class, () -> client.verify(data)).status);
        server.verify();
    }

    @Test
    void cancelAndReplaceVerifiedDraft() {
        String suite = prepare();
        write("delete", null, change);
        assertEquals(
                "CANCELLED",
                service.read(headers(), "version", p, v, null)
                        .body()
                        .get("state")
                        .asText());
        assertEquals(
                "VERIFIED",
                service.read(headers(), "suite", null, null, suite)
                        .body()
                        .get("state")
                        .asText());
        assertThrows(ManagementError.class, () -> write("publish", null, change));
        var replacement = service.write(headers(), "newVersion", p, null, null, draft.put("reason", "replace"));
        assertEquals(2, replacement.body().get("versionNo").intValue());
    }

    @Test
    void grantAndRevoke() {
        UUID editor = UUID.randomUUID();
        when(identity.inspect(any()))
                .thenReturn(new CatalogIdentity.Inspection(
                        true, editor, List.of("ADMIN", "CONTENT_EDITOR", "CONTENT_TESTS")));
        assertThrows(ManagementError.class, () -> service.read(headers(), "version", p, v, null));
        db.query("SELECT set_problem_editor(?,?::catalog_id,?,true,true,false,'delegate')", r -> {}, user, p, editor);
        String suite =
                write("createSuite", null, tests).get("testSuiteVersionId").asText();
        write("verify", suite, change);
        assertEquals(403, assertThrows(ManagementError.class, () -> write("activate", suite, change)).status);
        db.query("SELECT set_problem_editor(?,?::catalog_id,?,false,false,false,'end')", r -> {}, user, p, editor);
        assertEquals(
                403,
                assertThrows(ManagementError.class, () -> service.read(headers(), "suite", null, null, suite)).status);
    }

    @Test
    void verificationDoesNotHoldTransactionAndRejectsStaleResult() throws Exception {
        String suite =
                write("createSuite", null, tests).get("testSuiteVersionId").asText();
        var h = headers();
        var entered = new java.util.concurrent.CountDownLatch(1);
        var resume = new java.util.concurrent.CountDownLatch(1);
        when(judge.verify(any())).thenAnswer(inv -> {
            assertFalse(
                    org.springframework.transaction.support.TransactionSynchronizationManager
                            .isActualTransactionActive());
            entered.countDown();
            assertTrue(resume.await(12, java.util.concurrent.TimeUnit.SECONDS));
            return new JudgingClient.Verification("receipt", "runtime");
        });
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> service.write(h, "verify", p, v, suite, change));
            try {
                assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
                var failure =
                        assertThrows(ManagementError.class, () -> service.write(h, "verify", p, v, suite, change));
                assertEquals("OPERATION_IN_PROGRESS", failure.getMessage());
                write("patch", null, draft.put("title", "Changed during verification"));
            } finally {
                resume.countDown();
            }
            var error = assertThrows(java.util.concurrent.ExecutionException.class, first::get);
            assertEquals(412, ((ManagementError) error.getCause()).status);
            assertEquals(
                    "DRAFT",
                    service.read(headers(), "suite", null, null, suite)
                            .body()
                            .get("state")
                            .asText());
        }
    }

    @Test
    void twoWritersOneRevision() throws Exception {
        var h = headers();
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<Integer> writer = () -> {
                barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
                try {
                    return service.write(h, "patch", p, v, null, draft.deepCopy())
                            .status();
                } catch (ManagementError failure) {
                    return failure.status;
                }
            };
            var a = executor.submit(writer);
            var b = executor.submit(writer);
            assertEquals(java.util.Set.of(200, 412), java.util.Set.of(a.get(), b.get()));
        }
    }

    @Test
    void caseAndByteLimits() {
        var items = tests.withArray("cases");
        while (items.size() < 100) items.add(items.get(1).deepCopy());
        suite(tests);
        items.add(items.get(1).deepCopy());
        assertThrows(ManagementError.class, () -> suite(tests));
        items.removeAll();
        String block = "x".repeat(1048576);
        for (int i = 0; i < 16; i++)
            items.addObject()
                    .put("input", block)
                    .put("expectedOutput", block)
                    .put("mandatory", true)
                    .put("visibility", "HIDDEN");
        suite(tests);
        items.addObject()
                .put("input", "a")
                .put("expectedOutput", "")
                .put("mandatory", true)
                .put("visibility", "HIDDEN");
        assertThrows(ManagementError.class, () -> suite(tests));
    }

    @Test
    void rejectLargeAndMalformedRequests() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                        new ManagementController(service))
                .build();
        var root = "/api/v1/admin/problems";
        var bad = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        root + "/bad!/versions"))
                .andReturn()
                .getResponse();
        assertEquals(400, bad.getStatus());
        var large = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(root)
                        .contentType("application/json")
                        .content(new byte[1048577]))
                .andReturn()
                .getResponse();
        assertEquals(413, large.getStatus());
    }

    @Test
    void revokeWhileJudgingDoesNotSeal() {
        String suite =
                write("createSuite", null, tests).get("testSuiteVersionId").asText();
        when(judge.verify(any())).thenAnswer(inv -> {
            db.update("UPDATE problem_editor SET manage_tests=false WHERE problem_id=?", p);
            return new JudgingClient.Verification("ref", "runtime");
        });
        assertEquals(403, assertThrows(ManagementError.class, () -> write("verify", suite, change)).status);
        assertEquals(
                "DRAFT",
                db.queryForObject(
                        "SELECT state FROM test_suite_version WHERE test_suite_version_id=?", String.class, suite));
        assertEquals(
                0, db.queryForObject("SELECT count(*) FROM verification_claim WHERE actor=?", Integer.class, user));
    }

    @Test
    void replayVerificationAfterActivation() {
        String suite =
                write("createSuite", null, tests).get("testSuiteVersionId").asText();
        var h = headers();
        var first = service.write(h, "verify", p, v, suite, change);
        tag = first.etag();
        write("activate", suite, change);
        var copy = service.write(h, "verify", p, v, suite, change);
        assertEquals(first, copy);
        org.mockito.Mockito.verify(judge, org.mockito.Mockito.times(1)).verify(any());
    }

    @Test
    void comparatorChangesArePinned() {
        var versions = new VersionStore(db);
        UUID old = versions.get(p, v).comparator();
        write("patch", null, draft.put("title", "New title"));
        assertEquals(old, versions.get(p, v).comparator());
        write("patch", null, draft.put("comparator", "EXACT"));
        assertNotEquals(old, versions.get(p, v).comparator());
        String suite = prepare();
        write("publish", null, change);
        var config = service.runner(headers(), suite, "a", 1).get("comparatorConfig");
        assertEquals("EXACT", config.get("comparatorKey").asText());
        assertEquals("D08-D6-v1-EXACT", config.get("implementationRef").asText());
        assertTrue(config.get("versionNo").asLong() > 0);
    }

    @Test
    void boundary() {
        assertThrows(ManagementError.class, () -> write("patch", null, draft.put("memoryLimitBytes", 1048577)));
        ObjectNode c = (ObjectNode) tests.at("/cases/1");
        c.remove("expectedOutput");
        assertThrows(ManagementError.class, () -> suite(tests));
        c.put("expectedOutput", "");
        suite(tests);
        c.put("input", "à".repeat(524289));
        assertThrows(ManagementError.class, () -> suite(tests));
    }
}
