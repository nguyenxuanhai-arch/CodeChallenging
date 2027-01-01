package com.codechallenge.problem.problem_service.management;

import static com.codechallenge.problem.problem_service.management.ManagementError.unavailable;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Set;

record AttemptLease(
        String judgingRunId,
        String attemptId,
        String workerId,
        String receiptId,
        String problemVersionId,
        String testSuiteVersionId,
        String runtimeVersionId,
        long leaseGeneration,
        Instant expiresAt,
        String language,
        int timeLimitMs,
        long memoryLimitBytes,
        String validUntilClockSource) {
    static AttemptLease decode(JsonNode input) {
        if (input == null || !input.isObject() || input.size() != 13) throw unavailable();
        String lang = input.path("language").asText();
        if (!Set.of("C", "CPP", "JAVA", "PYTHON").contains(lang)
                || !"SUBMISSION_SERVER"
                        .equals(input.path("validUntilClockSource").textValue())) throw unavailable();
        try {
            return new AttemptLease(
                    id(input, "judgingRunId"),
                    id(input, "attemptId"),
                    id(input, "workerId"),
                    id(input, "receiptId"),
                    id(input, "problemVersionId"),
                    id(input, "testSuiteVersionId"),
                    id(input, "runtimeVersionId"),
                    positive(input, "leaseGeneration"),
                    Instant.parse(input.path("expiresAt").asText()),
                    lang,
                    Math.toIntExact(positive(input, "timeLimitMs")),
                    positive(input, "memoryLimitBytes"),
                    "SUBMISSION_SERVER");
        } catch (java.time.DateTimeException | ArithmeticException invalid) {
            throw unavailable();
        }
    }

    private static String id(JsonNode input, String field) {
        String value = input.path(field).textValue();
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")) throw unavailable();
        return value;
    }

    private static long positive(JsonNode input, String field) {
        var n = input.path(field);
        if (!n.isIntegralNumber() || !n.canConvertToLong() || n.longValue() < 1) throw unavailable();
        return n.longValue();
    }

    void check(String attempt, long generation, SuiteStore.Suite suite, String worker) {
        if (!workerId.equals(worker)
                || !testSuiteVersionId.equals(suite.id())
                || !problemVersionId.equals(suite.version())
                || !attemptId.equals(attempt)
                || leaseGeneration != generation
                || !expiresAt.isAfter(Instant.now())) throw new ManagementError(409, "LEASE_STALE");
    }
}
