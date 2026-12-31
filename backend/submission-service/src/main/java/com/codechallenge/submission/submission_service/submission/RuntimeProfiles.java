package com.codechallenge.submission.submission_service.submission;

import java.time.Instant;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "judging")
class RuntimeProfiles {
    private List<Submission.Profile> profiles = List.of();

    public void setProfiles(List<Submission.Profile> values) {
        if (values.stream().map(Submission.Profile::configId).distinct().count() != values.size())
            throw new IllegalArgumentException("Duplicate execution profile");
        profiles = List.copyOf(values);
    }

    record Metadata(
            String problemId,
            String problemVersionId,
            String testSuiteVersionId,
            String comparatorVersionId,
            String gradingConfigId,
            String language,
            long timeLimitMs,
            long memoryLimitMiB,
            int testCount,
            List<String> testCaseIds,
            List<String> mandatoryTestCaseIds) {}

    Submission.Profile target(String id) {
        return profiles.stream()
                .filter(p -> id.equals(p.configId()))
                .findFirst()
                .orElseThrow(Submission::missing);
    }

    Submission.Config resolve(Metadata m, String target) {
        var matches = profiles.stream()
                .filter(p -> target == null ? p.active() : target.equals(p.configId()))
                .filter(p -> p.language() != null
                        && p.language().equals(m.language())
                        && p.testSuiteVersionId() != null
                        && p.testSuiteVersionId().equals(m.testSuiteVersionId())
                        && p.comparatorVersionId() != null
                        && p.comparatorVersionId().equals(m.comparatorVersionId())
                        && p.gradingConfigId() != null
                        && p.gradingConfigId().equals(m.gradingConfigId()))
                .toList();
        if (matches.size() != 1) throw Submission.unavailable();
        var p = matches.getFirst();
        if (m.testCaseIds() == null
                || m.mandatoryTestCaseIds() == null
                || m.mandatoryTestCaseIds().isEmpty()
                || m.testCaseIds().size() != m.testCount()
                || m.testCaseIds().stream().distinct().count() != m.testCount()
                || m.mandatoryTestCaseIds().stream().distinct().count()
                        != m.mandatoryTestCaseIds().size()
                || !m.testCaseIds().containsAll(m.mandatoryTestCaseIds())
                || p.verifiedAt() == null
                || p.verifiedAt().isAfter(Instant.now())
                || Submission.blank(p.toolchain())
                || p.compileArgs() == null
                || p.runArgs() == null
                || p.runArgs().isEmpty()
                || p.runtimeDigest() == null
                || !p.runtimeDigest().matches("sha256:[a-f0-9]{64}")
                || p.cpuMs() != m.timeLimitMs()
                || m.memoryLimitMiB() > Long.MAX_VALUE / 1048576
                || m.memoryLimitMiB() <= 0
                || p.memoryBytes() != m.memoryLimitMiB() * 1048576) throw Submission.unavailable();
        var config = new Submission.Config(
                p.configId(),
                m.problemId(),
                m.problemVersionId(),
                m.testSuiteVersionId(),
                m.comparatorVersionId(),
                m.language(),
                p.runtimeDigest(),
                p.engineRevision(),
                p.cpuMs(),
                p.wallMs(),
                p.memoryBytes(),
                m.testCount(),
                true,
                m.gradingConfigId(),
                new Submission.Execution(
                        p.toolchain(),
                        p.compileArgs(),
                        p.runArgs(),
                        p.verifiedAt(),
                        m.testCaseIds(),
                        m.mandatoryTestCaseIds()));
        config.validate();
        return config;
    }
}
