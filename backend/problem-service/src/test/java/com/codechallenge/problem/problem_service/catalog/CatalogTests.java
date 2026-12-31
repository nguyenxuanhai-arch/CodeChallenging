package com.codechallenge.problem.problem_service.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@EnabledIfEnvironmentVariable(
        named = "SPRING_DATASOURCE_URL",
        matches = "jdbc:postgresql://(localhost|127[.]0[.]0[.]1):[0-9]+/(problem_test|service_test)")
class CatalogTests {
    static final String ROOT = "/api/v1/problems";
    static final ObjectMapper JSON = new ObjectMapper();
    static final UUID USER = UUID.randomUUID();
    static JdbcTemplate db;
    CatalogIdentity identity = mock(CatalogIdentity.class);
    CatalogService.VersionAccess access = mock(CatalogService.VersionAccess.class);
    CatalogService.ProgressReader reader = mock(CatalogService.ProgressReader.class);
    MockMvc mvc;

    @BeforeAll
    static void data() {
        String schema = "problem_catalog_" + UUID.randomUUID().toString().replace("-", "");
        String url = System.getenv("SPRING_DATASOURCE_URL");
        var source = new DriverManagerDataSource(
                url + "?currentSchema=" + schema,
                System.getenv().getOrDefault("SPRING_DATASOURCE_USERNAME", System.getenv("DB_USERNAME")),
                System.getenv().getOrDefault("SPRING_DATASOURCE_PASSWORD", System.getenv("DB_PASSWORD")));
        var flyway = Flyway.configure()
                .dataSource(source)
                .schemas(schema)
                .target("2")
                .load();
        assertEquals(2, flyway.migrate().migrationsExecuted);
        db = new JdbcTemplate(source);
        db.execute(
                """
            INSERT INTO problem(problem_id,slug,visibility,state)
                SELECT 'p'||n,'slug'||n,CASE WHEN n=5 THEN 'CLASS' ELSE 'PUBLIC' END,'DRAFT' FROM generate_series(1,6) n;
            INSERT INTO problem_version(problem_version_id,problem_id,version_no,title,difficulty,statement,input_spec,output_spec,
                constraints_text,languages,time_limit_ms,memory_limit_mib,edited_by,change_reason)
                SELECT 'v'||n,'p'||least(n,6),CASE WHEN n=7 THEN 2 ELSE 1 END,
                CASE WHEN n=1 THEN 'Đếm số' ELSE 'Tổng hai số' END,CASE WHEN n=1 THEN 'HARD' ELSE 'EASY' END,
                'statement','input','output','constraints',ARRAY['JAVA','CPP'],1000,256,gen_random_uuid(),'PRIVATE_MARKER'
                FROM generate_series(1,7) n;
            INSERT INTO topic VALUES ('array','Mảng');
            INSERT INTO tag VALUES ('dp','Quy hoạch động');
            INSERT INTO problem_version_topic VALUES ('v2','array'),('v3','array');
            INSERT INTO problem_version_tag VALUES ('v2','dp'),('v3','dp');
            INSERT INTO public_example VALUES ('v2',2,'sealed','4 4','8'),('v2',1,'sealed','2 3','5');
            UPDATE problem_version SET published_at='2026-01-01' WHERE problem_version_id<>'v4';
            UPDATE problem SET state='PUBLISHED', current_version_id=CASE WHEN problem_id='p6' THEN 'v7' ELSE replace(problem_id,'p','v') END
                WHERE problem_id<>'p4';
            """);
        flyway = Flyway.configure().dataSource(source).schemas(schema).load();
        assertEquals(2, flyway.migrate().migrationsExecuted);
        assertEquals(0, flyway.migrate().migrationsExecuted);
        assertEquals(7, db.queryForObject("SELECT count(*) FROM problem_version", Integer.class));
    }

    @BeforeEach
    void setup() {
        var repo = new CatalogRepository(new NamedParameterJdbcTemplate(db));
        var service = new CatalogService(
                repo, new CatalogCursor(JSON, "a".repeat(32)), identity, Optional.of(reader), Optional.of(access));
        mvc = MockMvcBuilders.standaloneSetup(new CatalogController(service)).build();
    }

    JsonNode read(String path) throws Exception {
        var result = mvc.perform(get(ROOT + path)).andExpect(status().isOk()).andReturn();
        return JSON.readTree(result.getResponse().getContentAsByteArray());
    }

    @Test
    void filtersAndStablePages() throws Exception {
        for (String sort : List.of("TITLE_ASC", "DIFFICULTY_ASC", "UPDATED_DESC")) {
            String base = "?q=ToNG hai&difficulty=EASY&topicId=array&tagId=dp&limit=1&sort=" + sort;
            var first = read(base);
            assertEquals("p2", first.at("/items/0/problemId").asText());
            String cursor = first.get("nextCursor").asText();
            var last = read(base + "&cursor=" + cursor);
            assertEquals("p3", last.at("/items/0/problemId").asText());
            assertTrue(last.get("nextCursor").isNull());
            mvc.perform(get(ROOT + "?cursor=" + cursor)).andExpect(status().isBadRequest());
        }
        assertEquals(1, read("?q=dem").get("items").size());
        assertEquals(2, read("?q=quy hoach").get("items").size());
        assertEquals(0, read("?q=_").get("items").size());
    }

    @Test
    void detailAllowlist() throws Exception {
        var value = read("/p2/versions/v2");
        assertEquals(8, value.size());
        assertEquals(6, value.get("problem").size());
        assertEquals(1000, value.at("/limits/timeLimitMs").asInt());
        assertEquals(256, value.at("/limits/memoryLimitMiB").asInt());
        assertEquals("JAVA", value.at("/languages/0").asText());
        assertEquals("v2", value.at("/problem/problemVersionId").asText());
        assertEquals(
                JSON.readTree("[{\"input\":\"2 3\",\"output\":\"5\"},{\"input\":\"4 4\",\"output\":\"8\"}]"),
                value.get("examples"));
        assertTrue(!value.toString().contains("PRIVATE_MARKER"));
    }

    @Test
    void restrictVersions() throws Exception {
        assertEquals(4, read("").get("items").size());
        for (String pair : List.of("p4/versions/v4", "p2/versions/v1", "p5/versions/v5", "p6/versions/v6"))
            mvc.perform(get(ROOT + "/" + pair).header("X-Role", "ADMIN")).andExpect(status().isNotFound());
        when(identity.current(any())).thenReturn(USER);
        when(access.permits(USER, "p5", "v5")).thenReturn(true, false);
        read("/p5/versions/v5");
        mvc.perform(get(ROOT + "/p5/versions/v5")).andExpect(status().isNotFound());
        mvc.perform(get(ROOT + "/p6/versions/v6")).andExpect(status().isNotFound());
    }

    @Test
    void progressBeforePagination() throws Exception {
        mvc.perform(get(ROOT + "?myStatus=SOLVED")).andExpect(status().isUnauthorized());
        when(identity.current(any())).thenReturn(USER);
        mvc.perform(get(ROOT + "?myStatus=SOLVED")).andExpect(status().isServiceUnavailable());
        when(reader.read(USER)).thenReturn(new CatalogQuery.Progress(USER, Set.of("p3"), Set.of("p3", "p2")));
        assertEquals(
                "p3", read("?limit=1&myStatus=SOLVED").at("/items/0/problemId").asText());
        assertEquals(1, read("?myStatus=ATTEMPTED").get("items").size());
        assertEquals(2, read("?myStatus=NOT_STARTED").get("items").size());
        var cursor = read("?limit=1").get("nextCursor").asText();
        when(identity.current(any())).thenReturn(UUID.randomUUID());
        mvc.perform(get(ROOT + "?limit=1&cursor=" + cursor)).andExpect(status().isBadRequest());
    }

    @Test
    void cursorRequiresUnchangedFiltersAndPageSize() throws Exception {
        var cursor = read("?limit=1&tagId=dp").get("nextCursor").asText();
        for (String params : List.of("limit=2&tagId=dp", "limit=1&tagId=other", "limit=1&tagId=dp&sort=TITLE_ASC")) {
            mvc.perform(get(ROOT + "?" + params + "&cursor=" + cursor)).andExpect(status().isBadRequest());
        }
        var result = mvc.perform(get(ROOT).param("q", "%"))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(
                0,
                JSON.readTree(result.getResponse().getContentAsByteArray())
                        .get("items")
                        .size());
        assertEquals(4, read("?limit=100").get("items").size());
    }

    @Test
    void missingProvidersDoNotExposeRestrictedContent() throws Exception {
        var repo = new CatalogRepository(new NamedParameterJdbcTemplate(db));
        var service = new CatalogService(
                repo, new CatalogCursor(JSON, "a".repeat(32)), identity, Optional.empty(), Optional.empty());
        mvc = MockMvcBuilders.standaloneSetup(new CatalogController(service)).build();
        when(identity.current(any())).thenReturn(USER);
        mvc.perform(get(ROOT + "?myStatus=SOLVED")).andExpect(status().isServiceUnavailable());
        mvc.perform(get(ROOT + "/p5/versions/v5")).andExpect(status().isNotFound());
        mvc.perform(get(ROOT + "/p6/versions/v6")).andExpect(status().isNotFound());
        read("/p2/versions/v2");
    }

    @Test
    void rejectInvalid() throws Exception {
        for (String param : List.of(
                "limit=0", "limit=101", "limit=1&limit=2", "q= ", "cursor=x", "sort=random", "tagId=!..", "page=5")) {
            var response = mvc.perform(get(ROOT + "?" + param))
                    .andExpect(status().isBadRequest())
                    .andReturn()
                    .getResponse();
            assertEquals(
                    "INVALID_REQUEST",
                    JSON.readTree(response.getContentAsByteArray()).get("code").asText());
        }
    }

    @Test
    void rollbackPublication() {
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(db.getDataSource()));
        assertThrows(
                DataAccessException.class,
                () -> tx.executeWithoutResult(s -> {
                    db.update("UPDATE problem_version SET title='rollback' WHERE problem_version_id='v4'");
                    db.update("UPDATE problem SET current_version_id='v4' WHERE problem_id='p4'");
                }));
        assertEquals(
                "Tổng hai số",
                db.queryForObject("SELECT title FROM problem_version WHERE problem_version_id='v4'", String.class));
    }

    @Test
    void publicationGuardsUseCatalogSchemaWithoutCallerSearchPath() {
        String schema = db.queryForObject("SELECT current_schema()", String.class);
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(db.getDataSource()));
        tx.executeWithoutResult(status -> {
            db.execute("SET LOCAL search_path TO pg_catalog");
            assertEquals(
                    1, db.update("UPDATE " + schema + ".problem SET current_version_id='v2' WHERE problem_id='p2'"));
            assertEquals(1, db.update("INSERT INTO " + schema + ".problem_version_tag VALUES ('v4','dp')"));
            status.setRollbackOnly();
        });
    }

    @Test
    void immutable() {
        for (String sql : List.of(
                "DELETE FROM public_example",
                "UPDATE problem_version SET title='other' WHERE problem_version_id='v1'",
                "UPDATE problem SET current_version_id='v4' WHERE problem_id='p4'",
                "DELETE FROM problem_version_tag")) assertThrows(DataAccessException.class, () -> db.execute(sql));
        assertEquals(2, db.queryForObject("SELECT count(*) FROM public_example", Integer.class));
    }
}
