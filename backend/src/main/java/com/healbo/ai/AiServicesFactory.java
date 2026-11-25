package com.healbo.ai;

import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.tool.ToolProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

@Component
public class AiServicesFactory {
    private final ChatModel chatModel;

    public AiServicesFactory(ChatModel chatModel) {
        this.chatModel = chatModel;
    }

    public MedicalAssistant medicalAssistant(
            ContentRetriever retriever,
            ToolProvider toolProvider,
            ChatMemoryProvider chatMemoryProvider
    ) {
        return AiServices.builder(MedicalAssistant.class)
            .chatModel(chatModel)
            .contentRetriever(retriever)
            .toolProvider(toolProvider)
            .chatMemoryProvider(chatMemoryProvider)
            .build();
    }

    public String modelName() {
        ChatRequestParameters parameters = chatModel.defaultRequestParameters();
        String modelName = parameters == null ? null : parameters.modelName();
        return modelName == null || modelName.isBlank() ? "unknown" : modelName;
    }

    @Bean
    public TriageAssistant triageAssistant() {
        TriageAssistant delegate = AiServices.builder(TriageAssistant.class)
            .chatModel(chatModel)
            .systemMessageProvider(memoryId -> """
                你是 Healbo 结构化科室分诊助手。只依据用户提供的症状和可用科室给出挂号建议。
                不做诊断、处方或个体化检查建议。只返回 JSON 对象，不要输出 Markdown 或其他文字。
                允许且仅允许以下字段：departmentIds、urgency、reasons、missingInformation、
                confidence、requiresEmergencyCare。
                urgency 只能是 EMERGENCY、URGENT、ROUTINE；confidence 必须是 0 到 1 之间的数字。
                departmentIds 只能包含可用科室 ID；信息不足时降低 confidence。
                reasons 和 missingInformation 由服务安全生成；不要生成或填写这两项，
                两者必须返回空数组 []。
                """)
            .build();
        String resolvedModelName = modelName();
        return new TriageAssistant() {
            @Override
            public TriageResult evaluate(String symptoms, String availableDepartments) {
                return delegate.evaluate(symptoms, availableDepartments);
            }

            @Override
            public String modelName() {
                return resolvedModelName;
            }
        };
    }
}
