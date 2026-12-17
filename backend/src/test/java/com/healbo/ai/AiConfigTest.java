package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.knowledge.KnowledgeRetriever;
import com.healbo.knowledge.MilvusKnowledgeStore;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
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
            AiProperties properties = ctx.getBean(AiProperties.class);
            assertThat(properties.embeddingDimension()).isEqualTo(3);
            assertThat(properties.embeddingBaseUrl()).isEqualTo(properties.baseUrl());
            assertThat(properties.embeddingApiKey()).isEqualTo(properties.apiKey());
            assertThat(ctx.getBean(OpenAiChatModel.class)).isNotNull();
            assertThat(ctx.getBean(OpenAiEmbeddingModel.class)).isNotNull();
            assertThat(ctx.getBeanFactory().getBeanDefinition("knowledgeStore").isLazyInit()).isTrue();
            assertThat(ctx).doesNotHaveBean(ChatMemoryProvider.class);
        });
    }

    @Test
    void sendsEmbeddingToLocalEndpointWithoutSendingChatApiKey() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        server.createContext("/v1/embeddings", exchange -> {
            try (exchange) {
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] response = """
                    {"object":"list","data":[{"object":"embedding","index":0,"embedding":[0.1,0.2,0.3]}],
                     "model":"Qwen3-Embedding-0.6B","usage":{"prompt_tokens":1,"total_tokens":1}}
                    """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            context.withPropertyValues(
                "healbo.ai.embedding-base-url=http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                "healbo.ai.embedding-model=Qwen3-Embedding-0.6B",
                "healbo.ai.milvus-collection=healbo_knowledge_qwen3_0_6b"
            ).run(ctx -> {
                AiProperties properties = ctx.getBean(AiProperties.class);
                assertThat(properties.apiKey()).isEqualTo("test-key");
                assertThat(properties.baseUrl()).isEqualTo("http://localhost:9999/v1");
                assertThat(properties.milvusCollection()).isEqualTo("healbo_knowledge_qwen3_0_6b");
                assertThat(ctx.getBean(EmbeddingModel.class).embed("医院资料").content().dimension()).isEqualTo(3);
                assertThat(authorization.get()).isNull();
                var body = new ObjectMapper().readTree(requestBody.get());
                assertThat(body.path("model").asText()).isEqualTo("Qwen3-Embedding-0.6B");
                assertThat(body.path("input").get(0).asText()).isEqualTo("医院资料");
            });
        } finally {
            server.stop(0);
        }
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
