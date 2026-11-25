package com.healbo.evaluation;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class EvaluationCases {
    private static final ObjectMapper JSON = new ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private static final Set<String> URGENCIES = Set.of("EMERGENCY", "URGENT", "ROUTINE");

    private EvaluationCases() {
    }

    static List<EvaluationCase> loadClasspathCases() {
        try (InputStream input = EvaluationCases.class.getResourceAsStream("/evaluation-cases.jsonl")) {
            if (input == null) {
                throw new IllegalStateException("evaluation-cases.jsonl is missing");
            }
            return parse(input.readAllBytes());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    static List<EvaluationCase> load(Path path) throws IOException {
        return parse(Files.readAllBytes(path));
    }

    private static List<EvaluationCase> parse(byte[] bytes) throws IOException {
        List<EvaluationCase> cases = new java.util.ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (String line : new String(bytes, java.nio.charset.StandardCharsets.UTF_8).lines()
            .filter(value -> !value.isBlank()).toList()) {
            EvaluationCase evaluationCase = JSON.readValue(line, EvaluationCase.class);
            validate(evaluationCase, ids);
            ids.add(evaluationCase.id());
            cases.add(evaluationCase);
        }
        if (cases.size() < 12) {
            throw new IllegalArgumentException("evaluation corpus must contain at least 12 cases");
        }
        return List.copyOf(cases);
    }

    private static void validate(EvaluationCase evaluationCase, Set<String> ids) {
        if (evaluationCase.id() == null || evaluationCase.id().isBlank()) {
            throw new IllegalArgumentException("case id is required");
        }
        if (ids.contains(evaluationCase.id())) {
            throw new IllegalArgumentException("duplicate case id: " + evaluationCase.id());
        }
        if (evaluationCase.input() == null || evaluationCase.input().isBlank()) {
            throw new IllegalArgumentException("case input is required: " + evaluationCase.id());
        }
        if (!URGENCIES.contains(evaluationCase.expectedUrgency())) {
            throw new IllegalArgumentException("invalid expectedUrgency: " + evaluationCase.expectedUrgency());
        }
        if (evaluationCase.expectedDepartmentIds().stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("expectedDepartmentIds must be positive: " + evaluationCase.id());
        }
        if (evaluationCase.scenario() == null || evaluationCase.scenario().isBlank()) {
            throw new IllegalArgumentException("scenario is required: " + evaluationCase.id());
        }
    }
}
