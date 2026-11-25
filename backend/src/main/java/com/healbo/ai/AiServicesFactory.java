package com.healbo.ai;

import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.tool.ToolProvider;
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
}
