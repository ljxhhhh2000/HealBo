package com.healbo.evaluation;

import java.util.List;

public record EvaluationReport(
    String mode,
    String status,
    int caseCount,
    int passed,
    int failed,
    List<EvaluationCaseResult> cases
) {
    public EvaluationReport {
        cases = List.copyOf(cases);
    }
}
