package com.codechallenge.problem.problem_service.catalog;

import java.util.Set;
import java.util.UUID;
import org.springframework.util.MultiValueMap;

record CatalogQuery(
        String q, String difficulty, String topicId, String tagId, String myStatus, String sort, int limit) {
    private static final Set<String> KEYS =
            Set.of("q", "difficulty", "topicId", "tagId", "myStatus", "sort", "limit", "cursor");

    static CatalogQuery parse(MultiValueMap<String, String> values) {
        values.forEach((key, list) -> {
            if (!KEYS.contains(key) || list.size() != 1 || list.getFirst().isBlank()) throw CatalogError.invalid();
        });
        String q = values.getFirst("q");
        String cursor = values.getFirst("cursor");
        if ((q != null && q.codePointCount(0, q.length()) > 120) || (cursor != null && cursor.length() > 2048))
            throw CatalogError.invalid();
        String size = values.getFirst("limit");
        if (size != null && !size.matches("[1-9][0-9]?|100")) throw CatalogError.invalid();
        String sort = choice(values.getFirst("sort"), Set.of("TITLE_ASC", "UPDATED_DESC", "DIFFICULTY_ASC"));
        return new CatalogQuery(
                q,
                choice(values.getFirst("difficulty"), Set.of("EASY", "MEDIUM", "HARD")),
                id(values.getFirst("topicId")),
                id(values.getFirst("tagId")),
                choice(values.getFirst("myStatus"), Set.of("SOLVED", "ATTEMPTED", "NOT_STARTED")),
                sort == null ? "UPDATED_DESC" : sort,
                size == null ? 20 : Integer.parseInt(size));
    }

    static String id(String value) {
        if (value != null && !value.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")) throw CatalogError.invalid();
        return value;
    }

    private static String choice(String value, Set<String> allowed) {
        if (value != null && !allowed.contains(value)) throw CatalogError.invalid();
        return value;
    }

    record Summary(
            String problemId,
            String problemVersionId,
            String title,
            String difficulty,
            java.util.List<String> topics,
            java.util.List<String> tags) {}

    record Page(java.util.List<Summary> items, String nextCursor) {}

    record Limits(int timeLimitMs, int memoryLimitMiB) {}

    record Example(String input, String output) {}

    record Detail(
            Summary problem,
            String statement,
            String inputSpec,
            String outputSpec,
            String constraints,
            java.util.List<String> languages,
            Limits limits,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                    com.fasterxml.jackson.databind.JsonNode comparison,
            java.util.List<Example> examples) {}

    record Key(String value, String id) {}

    record Row(Summary summary, Key key) {}

    record Progress(UUID user, Set<String> solved, Set<String> attempted) {}
}
