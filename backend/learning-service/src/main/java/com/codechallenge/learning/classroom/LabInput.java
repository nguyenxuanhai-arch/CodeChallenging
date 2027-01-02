package com.codechallenge.learning.classroom;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

record LabInput(
        String title,
        Instant opensAt,
        Instant deadlineAt,
        String timeZone,
        List<UUID> audienceMembershipIds,
        List<Item> items,
        String maxScore,
        Integer reminderLeadMinutes) {
    record Policy(String preset, List<String> allowedFunctions, Integer maxHintLevel, String reason) {}

    record Weight(String groupKey, String weight) {}

    record Item(
            String problemVersionId,
            String mode,
            String maxScore,
            List<String> languages,
            Policy aiPolicy,
            List<Weight> weights) {}

    record Deadline(Instant deadlineAt, String reason) {}

    record Restore(UUID membershipId, UUID labId, String reason) {}

    record AdmissionInput(
            UUID operationId, UUID userId, String problemVersionId, String language, String inputFingerprint) {}

    record GradeInput(String inputFingerprint, List<UUID> affectedReceiptIds) {}

    void validate() {
        LabError.require(title != null && !title.isBlank() && title.length() <= 240, "title");
        LabError.require(opensAt != null && deadlineAt != null && deadlineAt.isAfter(opensAt), "deadlineAt");
        try {
            ZoneId.of(timeZone);
        } catch (RuntimeException invalid) {
            throw new LabError(422, "INVALID_TIME_ZONE", "timeZone");
        }
        LabError.require(reminderLeadMinutes == null || reminderLeadMinutes == 1440, "reminderLeadMinutes");
        LabError.require(
                audienceMembershipIds != null
                        && !audienceMembershipIds.isEmpty()
                        && audienceMembershipIds.size() <= 1000
                        && audienceMembershipIds.stream().noneMatch(java.util.Objects::isNull)
                        && audienceMembershipIds.stream().distinct().count() == audienceMembershipIds.size(),
                "audienceMembershipIds");
        LabError.require(items != null && !items.isEmpty() && items.size() <= 100, "items");
        BigDecimal sum = BigDecimal.ZERO;
        for (int n = 0; n < items.size(); n++) {
            Item item = items.get(n);
            String field = "items[" + n + "]";
            LabError.require(
                    item != null
                            && item.problemVersionId() != null
                            && item.problemVersionId().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}"),
                    field);
            LabError.require(
                    Set.of("ALL_OR_NOTHING", "PARTIAL", "SUBTASK").contains(String.valueOf(item.mode())),
                    field + ".mode");
            LabError.require(
                    item.languages() != null
                            && !item.languages().isEmpty()
                            && item.languages().size() <= 4
                            && item.languages().stream()
                                    .allMatch(v -> v != null
                                            && Set.of("C", "CPP", "JAVA", "PYTHON")
                                                    .contains(v))
                            && item.languages().stream().distinct().count()
                                    == item.languages().size(),
                    field + ".languages");
            policy(item.aiPolicy(), field + ".aiPolicy");
            sum = sum.add(decimal(item.maxScore(), field + ".maxScore"));
        }
        LabError.require(sum.compareTo(decimal(maxScore, "maxScore")) == 0, "maxScore");
    }

    static BigDecimal decimal(String value, String field) {
        LabError.require(value != null && value.length() <= 40 && value.matches("[0-9]+(?:\\.[0-9]+)?"), field);
        var score = new BigDecimal(value);
        LabError.require(score.signum() > 0, field);
        return score;
    }

    private static void policy(Policy p, String field) {
        LabError.require(
                p != null
                        && Set.of("OFF", "LIMITED", "EXTENDED").contains(String.valueOf(p.preset()))
                        && p.allowedFunctions() != null
                        && p.allowedFunctions().size() <= 4
                        && p.allowedFunctions().stream()
                                .allMatch(v -> v != null
                                        && Set.of("AI-01", "AI-02", "AI-03", "AI-04")
                                                .contains(v))
                        && p.allowedFunctions().stream().distinct().count()
                                == p.allowedFunctions().size()
                        && p.maxHintLevel() != null
                        && p.maxHintLevel() >= 0
                        && p.maxHintLevel() <= 3,
                field);
        LabError.require(!p.preset().equals("OFF") || p.allowedFunctions().isEmpty() && p.maxHintLevel() == 0, field);
        LabError.require(p.maxHintLevel() == 0 || p.allowedFunctions().contains("AI-02"), field);
        LabError.require(
                p.reason() != null && !p.reason().isBlank() && p.reason().length() <= 500, field + ".reason");
    }
}
