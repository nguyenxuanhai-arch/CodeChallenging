package com.codechallenge.judging.judging_service.queue;

import com.codechallenge.judging.judging_service.execution.Judge;
import com.codechallenge.judging.judging_service.execution.OutputRule;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;

record WorkerPlan(Judge.Plan plan, List<String> testIds, List<String> executionOrder) {
    static WorkerPlan create(JsonNode lease, JsonNode config, JsonNode suite, Judge.Limits limits) {
        for (String name : List.of("attemptId", "leaseGeneration", "testSuiteVersionId")) {
            require(lease.required(name).equals(config.required(name))
                    && lease.required(name).equals(suite.required(name)));
        }
        require(lease.required("judgingRunId").equals(config.required("judgingRunId")));
        require(lease.required("problemVersionId").equals(suite.required("problemVersionId")));
        var comparator = suite.required("comparatorConfig");
        require(config.required("comparatorVersionId").equals(comparator.required("comparatorVersionId")));
        var ids = strings(config.required("testCaseIds"));
        var mandatory = strings(config.required("mandatoryTestCaseIds"));
        require(!ids.isEmpty() && !mandatory.isEmpty() && ids.containsAll(mandatory));

        var tests = new LinkedHashMap<String, Judge.Test>();
        var observedMandatory = new HashSet<String>();
        for (var item : suite.required("cases")) {
            String id = string(item, "testCaseId");
            require(item.required("mandatory").isBoolean());
            if (item.get("mandatory").asBoolean()) observedMandatory.add(id);
            require(tests.put(
                            id,
                            new Judge.Test(
                                    string(item, "input").getBytes(StandardCharsets.UTF_8),
                                    string(item, "expectedOutput").getBytes(StandardCharsets.UTF_8)))
                    == null);
        }
        require(List.copyOf(tests.keySet()).equals(ids) && observedMandatory.equals(new HashSet<>(mandatory)));
        var scoring = config.required("scoring");
        var mode = Judge.Scoring.valueOf(string(scoring, "mode"));
        var maximum = scoring.required("maximum").decimalValue();
        var groups = new ArrayList<Judge.Group>();
        var order = new ArrayList<String>();
        if (mode == Judge.Scoring.SUBTASK) {
            for (var group : scoring.required("groups")) {
                var refs = strings(group.required("testRefs"));
                require(!refs.isEmpty() && ids.containsAll(refs));
                var ordered = ids.stream().filter(refs::contains).toList();
                groups.add(new Judge.Group(
                        group.required("points").decimalValue(),
                        ordered.stream().map(tests::get).toList()));
                order.addAll(ordered);
            }
            require(order.size() == ids.size() && new HashSet<>(order).equals(tests.keySet()));
        } else {
            groups.add(new Judge.Group(maximum, List.copyOf(tests.values())));
            order.addAll(ids);
        }
        var plan = new Judge.Plan(
                mode,
                maximum,
                groups,
                outputRule(comparator),
                limits,
                mode == Judge.Scoring.PARTIAL
                        ? order.stream().map(mandatory::contains).toList()
                        : java.util.Collections.nCopies(order.size(), true));
        return new WorkerPlan(plan, ids, List.copyOf(order));
    }

    private static OutputRule outputRule(JsonNode comparator) {
        return switch (OutputRule.Mode.valueOf(string(comparator, "mode"))) {
            case EXACT -> OutputRule.EXACT;
            case TOKEN -> OutputRule.TOKEN;
            case NUMERIC -> {
                var positions = new HashSet<Integer>();
                for (var position : comparator.required("numericTokenPositions")) {
                    require(position.isIntegralNumber()
                            && position.canConvertToInt()
                            && positions.add(position.intValue()));
                }
                var tolerance = comparator.required("comparatorTolerance");
                yield new OutputRule(
                        OutputRule.Mode.NUMERIC,
                        positions,
                        new BigDecimal(string(tolerance, "absolute")),
                        new BigDecimal(string(tolerance, "relative")));
            }
        };
    }

    ObjectNode result(ObjectMapper mapper, JsonNode lease, Judge.Result result) {
        if (result.verdict() == Judge.Verdict.SYSTEM_ERROR) {
            return error(mapper, lease, "SANDBOX_UNAVAILABLE");
        }
        var body = envelope(mapper, lease)
                .put("outcome", "JUDGED")
                .put("cpuMs", result.maxCpuMicros() / 1000)
                .put("peakBytes", result.peakBytes());
        var outcomes = new HashMap<String, Judge.Outcome>();
        for (int i = 0; i < executionOrder.size(); i++) {
            outcomes.put(executionOrder.get(i), result.tests().get(i));
        }
        var tests = body.putArray("tests");
        for (int i = 0; i < testIds.size(); i++) {
            String id = testIds.get(i);
            var outcome = outcomes.get(id);
            var verdict = result.verdict() == Judge.Verdict.CE && i == 0 ? Judge.Verdict.CE : outcome.verdict();
            var test = tests.addObject()
                    .put("testCaseId", id)
                    .put("outcome", verdict == Judge.Verdict.AC ? "PASS" : verdict.name());
            if (verdict == Judge.Verdict.SKIPPED) test.put("skipReason", "EARLY_STOP");
            if (outcome.measurement() != null) {
                test.put("cpuMs", outcome.measurement().cpuMicros() / 1000)
                        .put("peakBytes", outcome.measurement().peakBytes());
            }
        }
        return body;
    }

    static ObjectNode error(ObjectMapper mapper, JsonNode lease, String code) {
        var body = envelope(mapper, lease).put("outcome", "SYSTEM_ERROR").put("infraErrorCode", code);
        body.putArray("tests");
        return body;
    }

    private static ObjectNode envelope(ObjectMapper mapper, JsonNode lease) {
        return mapper.createObjectNode()
                .put("operationId", string(lease, "attemptId"))
                .put("workerId", string(lease, "workerId"))
                .put("testSuiteVersionId", string(lease, "testSuiteVersionId"))
                .put("leaseGeneration", lease.required("leaseGeneration").longValue());
    }

    static String string(JsonNode value, String field) {
        var node = value.required(field);
        require(node.isTextual());
        return node.asText();
    }

    static List<String> commands(JsonNode array) {
        require(array.isArray());
        var commands = new ArrayList<String>();
        for (var item : array) {
            require(item.isTextual());
            commands.add(item.asText());
        }
        return List.copyOf(commands);
    }

    private static List<String> strings(JsonNode array) {
        require(array.isArray());
        var seen = new java.util.LinkedHashSet<String>();
        for (var item : array) require(item.isTextual() && !item.asText().isBlank() && seen.add(item.asText()));
        return List.copyOf(seen);
    }

    static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid pinned execution plan");
    }
}
