package com.healbo.ai;

import com.healbo.knowledge.MilvusKnowledgeStore;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AiConfig {
    @Bean
    OpenAiChatModel chatModel(AiProperties properties) {
        return OpenAiChatModel.builder()
            .baseUrl(properties.baseUrl())
            .apiKey(properties.apiKey())
            .modelName(properties.chatModel())
            .temperature(0.2)
            .build();
    }

    @Bean
    OpenAiEmbeddingModel embeddingModel(AiProperties properties) {
        return OpenAiEmbeddingModel.builder()
            .baseUrl(properties.baseUrl())
            .apiKey(properties.apiKey())
            .modelName(properties.embeddingModel())
            .build();
    }

    @Bean
    @ConditionalOnMissingBean(ChatMemoryProvider.class)
    ChatMemoryProvider chatMemoryProvider() {
        return memoryId -> MessageWindowChatMemory.builder()
            .id(memoryId)
            .maxMessages(20)
            .build();
    }

    @Bean
    @Lazy
    MilvusKnowledgeStore knowledgeStore(AiProperties properties, EmbeddingModel embeddingModel) {
        if (embeddingModel.dimension() != properties.embeddingDimension()) {
            throw new IllegalStateException("Embedding 维度与 Milvus collection 配置不一致");
        }
        return new MilvusKnowledgeStore(
            properties.milvusHost(),
            properties.milvusPort(),
            "healbo_knowledge",
            properties.embeddingDimension()
        );
    }
}
