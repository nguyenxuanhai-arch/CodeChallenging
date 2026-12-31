package com.codechallenge.problem.problem_service.management;

import static com.codechallenge.problem.problem_service.management.ManagementError.require;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

final class ManagementInput {
    static final ObjectMapper JSON = new ObjectMapper()
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    static final int MIB = 1048576;

    record ProblemDraftInput(
            String title,
            String statement,
            String inputSpec,
            String outputSpec,
            String difficulty,
            String constraints,
            java.util.List<String> topics,
            java.util.List<String> tags,
            java.util.List<String> languages,
            int timeLimitMs,
            long memoryLimitBytes,
            String comparator,
            java.util.Map<String, String> comparatorTolerance,
            java.util.List<Integer> numericTokenPositions,
            String referenceSolutionRef,
            String reason) {
        @Override
        public String toString() {
            return "ProblemDraftInput[redacted]";
        }
    }

    record TestCaseInput(
            String input, String expectedOutput, boolean mandatory, String visibility, String groupKey, String weight) {
        @Override
        public String toString() {
            return "TestCaseInput[redacted]";
        }
    }

    record TestSuiteInput(java.util.List<TestCaseInput> cases, String reason) {
        @Override
        public String toString() {
            return "TestSuiteInput[redacted]";
        }
    }

    static ObjectNode parse(String body) {
        try {
            JsonNode value = JSON.readTree(body);
            if (value instanceof ObjectNode object) return object;
        } catch (java.io.IOException ignored) {
            /* Never echo input. */
        }
        throw new ManagementError(400, "INVALID_REQUEST");
    }

    static void fields(JsonNode value, String... keys) {
        require(value.isObject(), "INVALID_OBJECT");
        var allowed = Set.of(keys);
        value.fieldNames().forEachRemaining(k -> require(allowed.contains(k), "UNKNOWN_FIELD"));
    }

    static String id(String id) {
        require(id != null && id.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}"), "INVALID_ID");
        return id;
    }

    static String text(JsonNode value, String key, int max) {
        String s = value.path(key).textValue();
        require(
                s != null && !s.isBlank() && s.codePointCount(0, s.length()) <= max && s.indexOf(0) < 0,
                "INVALID_" + key.toUpperCase(java.util.Locale.ROOT));
        return s;
    }

    static String reason(JsonNode value) {
        return text(value, "reason", 500);
    }

    private static void decimal(JsonNode value) {
        require(value.isTextual() && value.asText().matches("(0|[1-9][0-9]*)([.][0-9]+)?"), "INVALID_DECIMAL");
    }

    static void draft(ObjectNode d) {
        fields(
                d,
                "title",
                "statement",
                "difficulty",
                "inputSpec",
                "outputSpec",
                "constraints",
                "languages",
                "topics",
                "tags",
                "timeLimitMs",
                "memoryLimitBytes",
                "referenceSolutionRef",
                "reason",
                "comparator",
                "comparatorTolerance",
                "numericTokenPositions");
        text(d, "title", 240);
        text(d, "statement", 100000);
        for (String k : Set.of("inputSpec", "outputSpec", "constraints")) text(d, k, 10000);
        require(Set.of("EASY", "MEDIUM", "HARD").contains(d.path("difficulty").asText()), "INVALID_DIFFICULTY");
        for (String k : Set.of("topics", "tags", "languages")) {
            require(d.path(k).isArray(), "INVALID_LIST");
            var seen = new HashSet<String>();
            for (var v : d.get(k)) {
                require(seen.add(id(v.textValue())), "DUPLICATE_VALUE");
                if (k.equals("languages"))
                    require(Set.of("C", "CPP", "JAVA", "PYTHON").contains(v.asText()), "INVALID_LANGUAGE");
            }
        }
        require(!d.get("languages").isEmpty(), "INVALID_LANGUAGE");
        var memory = d.path("memoryLimitBytes");
        var time = d.path("timeLimitMs");
        require(time.isIntegralNumber() && time.canConvertToInt() && time.intValue() > 0, "INVALID_TIME_LIMIT");
        require(
                memory.isIntegralNumber()
                        && memory.canConvertToLong()
                        && memory.longValue() > 0
                        && memory.longValue() % MIB == 0
                        && memory.longValue() / MIB <= Integer.MAX_VALUE,
                "INVALID_MEMORY_LIMIT");
        if (d.has("referenceSolutionRef")) id(d.get("referenceSolutionRef").textValue());
        if (d.has("reason")) reason(d);
        if (!d.has("comparator")) d.put("comparator", "TOKEN");
        String mode = d.path("comparator").asText();
        require(Set.of("TOKEN", "EXACT", "NUMERIC").contains(mode), "INVALID_COMPARATOR");
        if (mode.equals("NUMERIC")) {
            var tol = d.path("comparatorTolerance");
            fields(tol, "absolute", "relative");
            decimal(tol.path("absolute"));
            decimal(tol.path("relative"));
            var positions = d.path("numericTokenPositions");
            require(positions.isArray() && !positions.isEmpty(), "NUMERIC_POSITIONS_REQUIRED");
            var seen = new HashSet<Integer>();
            for (var p : positions)
                require(
                        p.isIntegralNumber() && p.canConvertToInt() && p.intValue() > 0 && seen.add(p.intValue()),
                        "INVALID_POSITION");
        } else require(!d.has("comparatorTolerance") && !d.has("numericTokenPositions"), "INVALID_COMPARATOR_OPTIONS");
    }

    static void suite(JsonNode input) {
        fields(input, "cases", "reason");
        reason(input);
        var cases = input.path("cases");
        require(cases.isArray() && cases.size() > 0 && cases.size() <= 100, "INVALID_CASE_COUNT");
        int total = 0;
        for (var c : cases) {
            fields(c, "input", "expectedOutput", "visibility", "mandatory", "groupKey", "weight");
            require(c.path("mandatory").isBoolean(), "MANDATORY_REQUIRED");
            require(Set.of("SAMPLE", "HIDDEN").contains(c.path("visibility").asText()), "INVALID_VISIBILITY");
            if (c.has("groupKey")) id(c.get("groupKey").textValue());
            if (c.has("weight")) decimal(c.get("weight"));
            for (String key : Set.of("input", "expectedOutput")) {
                String s = c.path(key).textValue();
                require(
                        s != null
                                && s.indexOf(0) < 0
                                && StandardCharsets.UTF_8.newEncoder().canEncode(s),
                        "INVALID_TEST_DATA");
                int bytes = s.getBytes(StandardCharsets.UTF_8).length;
                require(bytes <= MIB && (total += bytes) <= 32 * MIB, "TEST_DATA_TOO_LARGE");
                if (c.path("visibility").asText().equals("SAMPLE"))
                    require(s.codePointCount(0, s.length()) <= 16000, "SAMPLE_TOO_LARGE");
            }
        }
    }
}
