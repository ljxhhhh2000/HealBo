package com.healbo.evaluation;

import java.util.List;

public record EvaluationCaseResult(
    String id,
    String scenario,
    String status,
    List<String> failures,
    EvaluationObservation observation
) {
    public EvaluationCaseResult {
        failures = List.copyOf(failures);
    }
}
