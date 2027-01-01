package com.codechallenge.submission.submission_service.submission;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class Submission {
    private Submission() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Actor(boolean active, UUID sub, Set<String> roles) {
        UUID admin() {
            if (roles == null || !roles.contains("ADMIN")) throw new Failure(403, "FORBIDDEN");
            return sub;
        }
    }

    record Input(String problemVersionId, String language, String sourceCode, String labItemId) {
        void validate() {
            if (blank(problemVersionId)
                    || blank(sourceCode)
                    || blank(language)
                    || !Set.of("C", "CPP", "JAVA", "PYTHON").contains(language)
                    || (labItemId != null && blank(labItemId))) throw invalid();
        }

        @Override
        public String toString() {
            return "Input[redacted]";
        }
    }

    record Profile(
            String configId,
            String language,
            String testSuiteVersionId,
            String comparatorVersionId,
            String gradingConfigId,
            String runtimeDigest,
            String engineRevision,
            String toolchain,
            List<String> compileArgs,
            List<String> runArgs,
            Instant verifiedAt,
            long cpuMs,
            long wallMs,
            long memoryBytes,
            boolean active) {}

    record Execution(
            String toolchain,
            List<String> compileArgs,
            List<String> runArgs,
            Instant verifiedAt,
            List<String> testCaseIds,
            List<String> mandatoryTestCaseIds) {}

    record Config(
            String configId,
            String problemId,
            String problemVersionId,
            String testSuiteVersionId,
            String comparatorVersionId,
            String language,
            String runtimeDigest,
            String engineRevision,
            long cpuMs,
            long wallMs,
            long memoryBytes,
            int testCount,
            boolean verified,
            String gradingConfigId,
            Execution execution) {
        void validate() {
            if (!verified
                    || blank(gradingConfigId)
                    || blank(configId)
                    || blank(problemId)
                    || blank(problemVersionId)
                    || blank(testSuiteVersionId)
                    || blank(comparatorVersionId)
                    || blank(language)
                    || blank(runtimeDigest)
                    || blank(engineRevision)
                    || testCount < 1
                    || cpuMs <= 0
                    || wallMs <= 0
                    || memoryBytes <= 0) throw unavailable();
        }
    }

    record Group(int ordinal, BigDecimal points, List<String> testRefs) {}

    record Scoring(String mode, BigDecimal maximum, List<Group> groups) {
        void validate(int count) {
            if (maximum == null || maximum.signum() <= 0 || groups == null || mode == null) throw unavailable();
            if (!mode.equals("SUBTASK")) {
                if (!groups.isEmpty() || !Set.of("PARTIAL", "ALL_OR_NOTHING").contains(mode)) throw unavailable();
                return;
            }
            var tests = new java.util.HashSet<String>();
            var ids = new java.util.HashSet<Integer>();
            BigDecimal sum = BigDecimal.ZERO;
            for (Group group : groups) {
                if (group == null
                        || !ids.add(group.ordinal())
                        || group.points() == null
                        || group.points().signum() <= 0
                        || group.testRefs() == null
                        || group.testRefs().isEmpty()) throw unavailable();
                for (String ref : group.testRefs()) if (blank(ref) || !tests.add(ref)) throw unavailable();
                sum = sum.add(group.points());
            }
            if (tests.size() != count || sum.compareTo(maximum) != 0) throw unavailable();
        }

        BigDecimal score(String verdict, int passed, int total, Set<Integer> won) {
            if (verdict == null
                    || !Set.of("AC", "WA", "CE", "RE", "TLE", "MLE", "SYSTEM_ERROR")
                            .contains(verdict)
                    || total < 1
                    || passed < 0
                    || passed > total
                    || won == null) throw invalid();
            if (verdict.equals("SYSTEM_ERROR")) return null;
            if (verdict.equals("AC") != (passed == total) || verdict.equals("CE") && passed != 0) throw invalid();
            if (!mode.equals("SUBTASK") && !won.isEmpty()) throw invalid();
            if (mode.equals("PARTIAL")) {
                return maximum.multiply(BigDecimal.valueOf(passed))
                        .divide(BigDecimal.valueOf(total), MathContext.DECIMAL128);
            }
            if (mode.equals("ALL_OR_NOTHING")) return passed == total ? maximum : BigDecimal.ZERO;
            var achieved =
                    groups.stream().filter(g -> won.contains(g.ordinal())).toList();
            int required = achieved.stream().mapToInt(g -> g.testRefs().size()).sum();
            if (achieved.size() != won.size() || required > passed || total - passed < groups.size() - won.size())
                throw invalid();
            return achieved.stream().map(Group::points).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    record Admission(
            String operationId,
            String userId,
            String admissionId,
            String classId,
            String labId,
            String labItemId,
            String labVersionId,
            String labItemVersionId,
            String assignmentRevisionId,
            String membershipRevisionId,
            String deadlineVersionId,
            Instant opensAt,
            Instant deadlineAt,
            Instant expiresAt,
            Boolean allowLate,
            String gradingConfigId,
            String problemVersionId,
            String testSuiteVersionId,
            String aiPolicyVersionId,
            Instant authorizedAt,
            Scoring scoring) {
        void validate(UUID op, UUID user, Input input) {
            if (!op.toString().equals(operationId)
                    || !user.toString().equals(userId)
                    || !input.labItemId().equals(labItemId)
                    || !input.problemVersionId().equals(problemVersionId)
                    || blank(testSuiteVersionId)
                    || blank(aiPolicyVersionId)
                    || authorizedAt == null
                    || allowLate == null
                    || blank(admissionId)
                    || blank(classId)
                    || blank(labId)
                    || blank(labVersionId)
                    || blank(labItemVersionId)
                    || blank(assignmentRevisionId)
                    || blank(membershipRevisionId)
                    || blank(deadlineVersionId)
                    || opensAt == null
                    || deadlineAt == null
                    || expiresAt == null
                    || opensAt.isAfter(deadlineAt)
                    || scoring == null
                    || authorizedAt.isAfter(Instant.now())
                    || authorizedAt.isBefore(opensAt)
                    || !authorizedAt.isBefore(expiresAt)
                    || blank(gradingConfigId)) throw unavailable();
        }

        boolean eligible(Instant now) {
            if (!now.isBefore(expiresAt) || now.isBefore(opensAt) || now.isAfter(deadlineAt) && !allowLate)
                throw new Failure(409, "ADMISSION_EXPIRED");
            return !now.isAfter(deadlineAt);
        }
    }

    record Receipt(
            UUID receiptId,
            long receiptOrder,
            Instant receivedAt,
            String deadlineVersionId,
            boolean eligibleForGrade) {}

    record Candidate(UUID receiptId, long receiptOrder, Instant receivedAt, BigDecimal numerator, int denominator)
            implements Comparable<Candidate> {
        @Override
        public int compareTo(Candidate other) {
            int score = other.numerator
                    .multiply(BigDecimal.valueOf(denominator))
                    .compareTo(numerator.multiply(BigDecimal.valueOf(other.denominator)));
            if (score != 0) return score;
            int time = receivedAt.compareTo(other.receivedAt);
            return time != 0 ? time : Long.compare(receiptOrder, other.receiptOrder);
        }
    }

    record Rejudge(
            List<UUID> receiptIds,
            @com.fasterxml.jackson.annotation.JsonProperty("evaluationConfigId") String configId,
            String reason,
            String sourceConfigId) {
        Rejudge(List<UUID> receipts, String target, String reason) {
            this(receipts, target, reason, null);
        }
    }

    record Completion(
            UUID operationId,
            UUID runId,
            UUID attemptId,
            long generation,
            String workerId,
            String verdict,
            int passed,
            Set<Integer> passedGroups,
            long cpuMs,
            long wallMs,
            long peakBytes) {}

    static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    static Failure invalid() {
        return new Failure(422, "INVALID_SUBMISSION");
    }

    static Failure unavailable() {
        return new Failure(503, "DEPENDENCY_UNAVAILABLE");
    }

    static Failure missing() {
        return new Failure(404, "NOT_FOUND");
    }

    static class Failure extends RuntimeException {
        final int status;

        Failure(int status, String code) {
            super(code);
            this.status = status;
        }
    }
}
