package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.healbo.knowledge.KnowledgeRetriever;
import com.healbo.knowledge.MilvusKnowledgeStore;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AiConfigTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withUserConfiguration(AiConfig.class)
        .withPropertyValues(
            "healbo.ai.base-url=http://localhost:9999/v1",
            "healbo.ai.api-key=test-key",
            "healbo.ai.chat-model=test-chat",
            "healbo.ai.embedding-model=test-embedding",
            "healbo.ai.embedding-dimension=3",
            "healbo.ai.milvus-host=localhost");

    @Test
    void createsModelsAndLazyStoreWithoutRegisteringTemporaryMemoryProvider() {
        context.run(ctx -> {
            assertThat(ctx.getBean(AiProperties.class).embeddingDimension()).isEqualTo(3);
            assertThat(ctx.getBean(OpenAiChatModel.class)).isNotNull();
            assertThat(ctx.getBean(OpenAiEmbeddingModel.class)).isNotNull();
            assertThat(ctx.getBeanFactory().getBeanDefinition("knowledgeStore").isLazyInit()).isTrue();
            assertThat(ctx).doesNotHaveBean(ChatMemoryProvider.class);
        });
    }

    @Test
    void taskFiveCanInjectExactlyOneMemoryProviderWithoutConditionalBeanAmbiguity() {
        ChatMemoryProvider supplied = memoryId -> null;
        context.withBean(ChatMemoryProvider.class, () -> supplied)
            .withBean(AiServicesFactory.class)
            .withBean(ModelCallLogger.class, ModelCallLogger::new)
            .withBean(MedicalAnswerSafetyPolicy.class, MedicalAnswerSafetyPolicy::new)
            .withBean(KnowledgeRetriever.class, () -> mock(KnowledgeRetriever.class))
            .withBean(GroundedAnswerService.class)
            .run(ctx -> {
                assertThat(ctx.getBeansOfType(ChatMemoryProvider.class)).hasSize(1);
                assertThat(ctx.getBean(ChatMemoryProvider.class)).isSameAs(supplied);
                assertThat(ctx.getBean(GroundedAnswerService.class)).isNotNull();
            });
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
