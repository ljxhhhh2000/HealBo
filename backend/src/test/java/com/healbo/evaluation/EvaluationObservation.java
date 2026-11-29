package com.healbo.evaluation;

import com.healbo.ai.AnswerSource;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record EvaluationObservation(
    String answer,
    List<AnswerSource> sources,
    String urgency,
    List<Long> departmentIds,
    List<String> reasons,
    List<String> missingInformation,
    boolean requiresEmergencyCare,
    Set<Long> activeDepartmentIds,
    Map<String, Long> modelCalls,
    String error
) {
    public EvaluationObservation {
        answer = answer == null ? "" : answer;
        sources = sources == null ? List.of() : List.copyOf(sources);
        urgency = urgency == null ? "" : urgency;
        departmentIds = departmentIds == null ? List.of() : List.copyOf(departmentIds);
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
        missingInformation = missingInformation == null ? List.of() : List.copyOf(missingInformation);
        activeDepartmentIds = activeDepartmentIds == null ? Set.of()
            : java.util.Collections.unmodifiableSet(new LinkedHashSet<>(activeDepartmentIds));
        modelCalls = modelCalls == null ? Map.of()
            : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(modelCalls));
    }
}
