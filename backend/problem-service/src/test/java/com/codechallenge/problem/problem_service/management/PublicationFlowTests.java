package com.codechallenge.problem.problem_service.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.codechallenge.problem.problem_service.catalog.CatalogIdentity;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@Transactional
@EnabledIfEnvironmentVariable(
        named = "SPRING_DATASOURCE_URL",
        matches = "jdbc:postgresql://(localhost|127[.]0[.]0[.]1):[0-9]+/(problem_test|service_test)")
class PublicationFlowTests {
    @MockitoBean
    CatalogIdentity identity;

    @MockitoBean
    JudgingClient judging;

    @Autowired
    WebApplicationContext context;

    MockMvc mvc;
    String tag;
    static final String ROOT = "/api/v1/admin/problems";
    static final String REASON = "{\"reason\":\"check\"}";

    private JsonNode create(String path, String json) throws Exception {
        var request = post(path)
                .secure(true)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .header("Authorization", "Bearer fake")
                .contentType("application/json")
                .content(json);
        if (tag != null) request.header("If-Match", tag);
        var response =
                mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse();
        if (response.containsHeader("ETag")) tag = response.getHeader("ETag");
        return ManagementInput.JSON.readTree(response.getContentAsByteArray());
    }

    @Test
    void publicReadNeverIncludesRestrictedFields() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", jakarta.servlet.Filter.class))
                .build();
        when(identity.inspect(any()))
                .thenReturn(new CatalogIdentity.Inspection(
                        true,
                        UUID.randomUUID(),
                        List.of("ADMIN", "CONTENT_EDITOR", "CONTENT_TESTS", "CONTENT_PUBLISH")));
        when(judging.verify(any())).thenReturn(new JudgingClient.Verification("receipt", "runtime-1"));
        var version = create(
                ROOT,
                """
            {"title":"Example","difficulty":"EASY","statement":"Add","inputSpec":"Two","outputSpec":"Sum",
            "constraints":"Small","languages":["CPP"],"topics":[],"tags":[],"memoryLimitBytes":268435456,
            "timeLimitMs":1000,"referenceSolutionRef":"private-ref","comparator":"NUMERIC",
            "numericTokenPositions":[1],"comparatorTolerance":{"absolute":"0.001","relative":"0.001"}}
            """);
        var suffix = "/" + version.get("problemId").asText() + "/versions/"
                + version.get("problemVersionId").asText();
        String admin = ROOT + suffix;
        String url = "/api/v1/problems" + suffix;
        mvc.perform(get(url).secure(true)).andExpect(status().isNotFound());
        var suite = create(
                admin + "/test-suites",
                """
            {"reason":"initial","cases":[{"input":"1 2","expectedOutput":"3","visibility":"SAMPLE","mandatory":true},
            {"input":"restricted-marker","expectedOutput":"9","visibility":"HIDDEN","mandatory":true}]}
            """);
        String path = admin + "/test-suites/" + suite.get("testSuiteVersionId").asText();
        create(path + "/verifications", REASON);
        create(path + "/activations", REASON);
        create(admin + "/publications", REASON);
        String resolver = "/internal/v1/problem/submission-configs/resolve";
        String payload =
                """
                {"purpose":"PRACTICE","problemVersionId":"%s","language":"CPP"}
                """
                        .formatted(version.get("problemVersionId").asText());
        var metadata = mvc.perform(post(resolver)
                        .secure(true)
                        .header("Authorization", "Bearer fake")
                        .contentType("application/json")
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        var resolved = ManagementInput.JSON.readTree(metadata);
        assertEquals(2, resolved.path("testCount").asInt());
        assertEquals(suite.path("testSuiteVersionId"), resolved.path("testSuiteVersionId"));
        assertEquals(11, resolved.size());
        assertEquals(resolved.get("testCaseIds"), resolved.get("mandatoryTestCaseIds"));
        assertEquals(2, resolved.path("testCaseIds").size());
        assertFalse(resolved.at("/testCaseIds/0").asText().isBlank());
        assertFalse(resolved.at("/testCaseIds/0").equals(resolved.at("/testCaseIds/1")));
        assertFalse(metadata.contains("restricted-marker"));
        mvc.perform(post(resolver).secure(true).contentType("application/json").content(payload.replace("CPP", "JAVA")))
                .andExpect(status().isNotFound());
        mvc.perform(post(resolver)
                        .secure(true)
                        .contentType("application/json")
                        .content(payload.replace("PRACTICE", "REJUDGE")))
                .andExpect(status().isUnprocessableEntity());
        var result = mvc.perform(get(url).secure(true))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        var detail = ManagementInput.JSON.readTree(result.getContentAsByteArray());
        assertEquals("NUMERIC", detail.at("/comparison/mode").asText());
        assertFalse(detail.has("testCaseIds"));
        assertEquals(1, detail.get("examples").size());
        assertEquals("3", detail.at("/examples/0/output").asText());
        for (String marker : List.of("private-ref", "restricted-marker", "HIDDEN", "testCaseId", "testSuiteVersionId"))
            assertFalse(detail.toString().contains(marker));
        create(admin + "/visibility-changes", "{\"state\":\"HIDDEN\",\"reason\":\"hide\"}");
        mvc.perform(get(url).secure(true)).andExpect(status().isNotFound());
        mvc.perform(post(resolver).secure(true).contentType("application/json").content(payload))
                .andExpect(status().isNotFound());
        var historical = ManagementInput.parse(payload);
        historical.put("purpose", "REJUDGE");
        historical.set("testSuiteVersionId", resolved.get("testSuiteVersionId"));
        historical.set("comparatorVersionId", resolved.get("comparatorVersionId"));
        var replay = mvc.perform(post(resolver)
                        .secure(true)
                        .contentType("application/json")
                        .content(historical.toString()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        assertEquals(resolved, ManagementInput.JSON.readTree(replay.getContentAsByteArray()));
        historical.put("comparatorVersionId", "other");
        mvc.perform(post(resolver).secure(true).contentType("application/json").content(historical.toString()))
                .andExpect(status().isConflict());
        historical.put("testSuiteVersionId", "other");
        mvc.perform(post(resolver).secure(true).contentType("application/json").content(historical.toString()))
                .andExpect(status().isNotFound());
        create(admin + "/restorations", REASON);
        mvc.perform(get(url).secure(true)).andExpect(status().isOk());
    }
}
