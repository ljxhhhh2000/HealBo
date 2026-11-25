package com.healbo.ai;

import java.util.List;

public record TriageResult(
    List<Long> departmentIds,
    String urgency,
    List<String> reasons,
    List<String> missingInformation,
    double confidence,
    boolean requiresEmergencyCare
) {}
