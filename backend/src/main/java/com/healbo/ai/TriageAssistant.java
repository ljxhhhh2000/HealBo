package com.healbo.ai;

import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

@FunctionalInterface
public interface TriageAssistant {
    @UserMessage("""
        请仅依据症状和可用科室进行挂号分诊，不做诊断、处方或个体化检查建议。
        症状：{{symptoms}}
        可用科室：{{availableDepartments}}
        """)
    TriageResult evaluate(
        @V("symptoms") String symptoms,
        @V("availableDepartments") String availableDepartments
    );

    default String modelName() {
        return "unknown";
    }
}
