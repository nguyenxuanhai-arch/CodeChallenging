package com.codechallenge.judging.judging_service.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.codechallenge.judging.judging_service.execution.Judge;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class WorkerPlanTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void returnsResultsInPinnedOrderAfterGroupedExecution() throws Exception {
        var lease = json.readTree(
                """
                {"judgingRunId":"run","attemptId":"attempt","leaseGeneration":2,"workerId":"worker",
                 "testSuiteVersionId":"suite","problemVersionId":"version"}
                """);
        var config = json.readTree(
                """
                {"judgingRunId":"run","attemptId":"attempt","leaseGeneration":2,"testSuiteVersionId":"suite",
                 "comparatorVersionId":"comparator","testCaseIds":["a","b","c"],"mandatoryTestCaseIds":["a","b","c"],
                 "scoring":{"mode":"SUBTASK","maximum":10,"groups":[
                   {"ordinal":1,"points":7,"testRefs":["c","a"]},{"ordinal":2,"points":3,"testRefs":["b"]}]}}
                """);
        var suite = json.readTree(
                """
                {"attemptId":"attempt","leaseGeneration":2,"testSuiteVersionId":"suite","problemVersionId":"version",
                 "comparatorConfig":{"mode":"TOKEN","comparatorVersionId":"comparator"},"cases":[
                   {"testCaseId":"a","input":"","expectedOutput":"","mandatory":true},
                   {"testCaseId":"b","input":"","expectedOutput":"","mandatory":true},
                   {"testCaseId":"c","input":"","expectedOutput":"","mandatory":true}]}
                """);
        var plan = WorkerPlan.create(lease, config, suite, Judge.RUN);
        assertEquals(List.of("a", "c", "b"), plan.executionOrder());
        var outcomes = List.of(
                new Judge.Outcome(Judge.Verdict.WA, null),
                new Judge.Outcome(Judge.Verdict.SKIPPED, null),
                new Judge.Outcome(Judge.Verdict.AC, null));
        var result = plan.result(json, lease, new Judge.Result(Judge.Verdict.WA, null, outcomes, 0, 0));
        var tests = result.required("tests");
        assertEquals(
                List.of("a:WA", "b:PASS", "c:SKIPPED"),
                IntStream.range(0, tests.size())
                        .mapToObj(i -> tests.get(i).get("testCaseId").asText() + ":"
                                + tests.get(i).get("outcome").asText())
                        .toList());
        assertEquals("EARLY_STOP", tests.get(2).get("skipReason").asText());
        var badSuite = (com.fasterxml.jackson.databind.node.ObjectNode) suite.deepCopy();
        badSuite.put("leaseGeneration", 1);
        assertThrows(IllegalArgumentException.class, () -> WorkerPlan.create(lease, config, badSuite, Judge.RUN));
    }
}
