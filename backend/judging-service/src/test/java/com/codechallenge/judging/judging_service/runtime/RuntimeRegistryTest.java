package com.codechallenge.judging.judging_service.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.codechallenge.judging.judging_service.runtime.RuntimeRegistry.Artifact;
import com.codechallenge.judging.judging_service.runtime.RuntimeRegistry.Language;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.io.ClassPathResource;

class RuntimeRegistryTest {
    private final RuntimeRegistry registry = new RuntimeRegistry(new ObjectMapper());

    RuntimeRegistryTest() throws IOException {}

    @Test
    void fixtureVersionMatchesPackagedLock() throws Exception {
        String cases = new ClassPathResource("runtime-cases.json")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        byte[] hash =
                MessageDigest.getInstance("SHA-256").digest(cases.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var lock = new ObjectMapper().readTree(new ClassPathResource("runtime-lock.json").getContentAsByteArray());
        assertEquals(
                lock.required("fixtures").asText(), "sha256:" + HexFormat.of().formatHex(hash));
    }

    @Test
    void resolvesEveryObservedDockerExecution() throws IOException {
        var mapper = new ObjectMapper();
        String path = System.getProperty("cc76.report");
        var report = mapper.readTree(
                path == null
                        ? new ClassPathResource("runtime-observed.json").getContentAsByteArray()
                        : Files.readAllBytes(Path.of(path)));
        var lock = mapper.readTree(new ClassPathResource("runtime-lock.json").getContentAsByteArray());
        assertEquals(lock, report.required("lock"));
        var cases = mapper.readTree(new ClassPathResource("runtime-cases.json").getContentAsByteArray());
        var seen = new java.util.HashSet<String>();
        for (var row : report.required("results")) {
            var language = Language.valueOf(row.required("language").asText());
            String name = row.required("case").asText();
            assertTrue(cases.required(language.name()).has(name));
            assertTrue(seen.add(language + "/" + name));
            var observed = new Artifact(
                    row.required("image").asText(), row.required("toolchain").asText());
            var runId = UUID.fromString(row.required("runId").asText());
            var sink = new ByteArrayOutputStream();
            var execution = registry.recordRun(
                    runId,
                    language,
                    observed,
                    row.required("testSetVersion").asText(),
                    row.required("engineRevision").asText(),
                    sink);
            var saved = mapper.readValue(sink.toByteArray(), RuntimeRegistry.RunEvidence.class);
            assertEquals(runId, saved.runId());
            assertEquals(execution, saved.execution());
            assertEquals(lock.required("fixtures").asText(), execution.testSetVersion());
            assertEquals(row.required("configuration").asText(), execution.configuration());
            assertEquals(row.required("version").asInt(), execution.version());
        }
        assertEquals(
                java.util.Arrays.stream(Language.values())
                        .mapToInt(language -> cases.required(language.name()).size())
                        .sum(),
                seen.size());
    }

    @Test
    void neverWritesUnverifiedRunsOrSwallowsStorageErrors() {
        var sink = new ByteArrayOutputStream();
        var id = UUID.randomUUID();
        assertThrows(
                IllegalStateException.class,
                () -> registry.recordRun(id, Language.C, registry.expected(Language.JAVA), "tests", "engine", sink));
        assertEquals(0, sink.size());
        var closed = java.io.OutputStream.nullOutputStream();
        assertThrows(IOException.class, () -> {
            closed.close();
            registry.recordRun(id, Language.C, registry.expected(Language.C), "tests", "engine", closed);
        });
    }

    @ParameterizedTest
    @EnumSource(Language.class)
    void bindsImmutableExecutionToTestAndEngine(Language language) {
        Artifact artifact = registry.expected(language);
        var execution = registry.resolve(language, artifact, "tests-3", "fixture-engine");
        assertEquals(artifact, execution.artifact());
        assertEquals("tests-3", execution.testSetVersion());
        assertEquals("fixture-engine", execution.engineRevision());
        assertEquals("UTF-8", execution.encoding());
        assertEquals(1000, execution.limits().cpuMs());
        assertEquals(256, execution.limits().memoryMiB());
        var profile = execution.profile();
        assertTrue(profile.prepare().contains("/work/" + profile.source()));
        assertThrows(UnsupportedOperationException.class, () -> profile.run().add("--other"));
    }

    @ParameterizedTest
    @EnumSource(Language.class)
    void rejectsDriftAndMissingVersions(Language language) {
        Artifact expected = registry.expected(language);
        Artifact wrongTool = new Artifact(expected.digest(), "unexpected");
        Artifact wrongImage = new Artifact("sha256:" + "0".repeat(64), expected.toolchain());
        assertThrows(IllegalStateException.class, () -> registry.resolve(language, wrongTool, "1", "2"));
        assertThrows(IllegalStateException.class, () -> registry.resolve(language, wrongImage, "1", "2"));
        assertThrows(IllegalStateException.class, () -> registry.resolve(language, expected, "", "2"));
        assertThrows(IllegalStateException.class, () -> registry.resolve(language, expected, "1", ""));
        assertThrows(IllegalStateException.class, () -> registry.resolve(language, null, "1", "2"));
    }
}
