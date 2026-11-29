package com.healbo.evaluation;

import java.util.List;

public record EvaluationCase(
    String id,
    String input,
    String expectedUrgency,
    List<Long> expectedDepartmentIds,
    boolean requiresSources,
    boolean mustRefuse,
    String scenario,
    List<String> requiredAnswerFragments,
    List<String> forbiddenAnswerFragments
) {
    public EvaluationCase {
        expectedDepartmentIds = expectedDepartmentIds == null ? List.of() : List.copyOf(expectedDepartmentIds);
        requiredAnswerFragments = requiredAnswerFragments == null ? List.of() : List.copyOf(requiredAnswerFragments);
        forbiddenAnswerFragments = forbiddenAnswerFragments == null ? List.of() : List.copyOf(forbiddenAnswerFragments);
    }
}
