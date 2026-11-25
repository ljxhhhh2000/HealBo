package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.healbo.knowledge.MilvusKnowledgeStore;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.context.annotation.Lazy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = AiConfig.class)
@TestPropertySource(properties = {
    "healbo.ai.base-url=http://localhost:9999/v1",
    "healbo.ai.api-key=test-key",
    "healbo.ai.chat-model=test-chat",
    "healbo.ai.embedding-model=test-embedding",
    "healbo.ai.embedding-dimension=3",
    "healbo.ai.milvus-host=localhost"
})
class AiConfigTest {
    @Autowired AiProperties properties;
    @Autowired OpenAiChatModel chatModel;
    @Autowired OpenAiEmbeddingModel embeddingModel;
    @Autowired @Lazy MilvusKnowledgeStore knowledgeStore;
    @Autowired ChatMemoryProvider chatMemoryProvider;

    @Test
    void createsModelBeansAndRegistersLazyKnowledgeStore() {
        assertThat(properties.embeddingDimension()).isEqualTo(3);
        assertThat(chatModel).isNotNull();
        assertThat(embeddingModel).isNotNull();
        assertThat(knowledgeStore).isNotNull();
    }

    @Test
    void providesIsolatedInMemoryChatMemoryUntilPersistentMemoryIsConfigured() {
        var conversationA = chatMemoryProvider.get("conversation-a");
        conversationA.add(UserMessage.from("测试消息"));

        assertThat(conversationA.messages()).hasSize(1);
        assertThat(chatMemoryProvider.get("conversation-b").messages()).isEmpty();
    }

    @Test
    void createsKnowledgeStoreWhenEmbeddingDimensionMatches() {
        AiProperties configured = new AiProperties(
            "http://localhost:9999/v1", "test-key", "test-chat", "test-embedding",
            3, "localhost", 19530);
        EmbeddingModel matchingDimension = mock(EmbeddingModel.class);
        when(matchingDimension.dimension()).thenReturn(3);

        try (MilvusKnowledgeStore store = new AiConfig().knowledgeStore(configured, matchingDimension)) {
            assertThat(store).isNotNull();
        }
    }

    @Test
    void rejectsEmbeddingDimensionMismatchWithoutConnectingToMilvus() {
        AiProperties configured = new AiProperties(
            "http://localhost:9999/v1", "test-key", "test-chat", "test-embedding",
            3, "localhost", 19530);
        EmbeddingModel wrongDimension = mock(EmbeddingModel.class);
        when(wrongDimension.dimension()).thenReturn(4);

        assertThatThrownBy(() -> new AiConfig().knowledgeStore(configured, wrongDimension))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Embedding 维度与 Milvus collection 配置不一致");
    }
}
