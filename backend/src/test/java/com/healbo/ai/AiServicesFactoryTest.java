package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderResult;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AiServicesFactoryTest {
    @Test
    void buildsOfflineAssistantWithSafetyPromptRetrievedContextToolsAndMemory() {
        RecordingChatModel model = new RecordingChatModel();
        ToolProvider tools = mock(ToolProvider.class);
        when(tools.provideTools(any())).thenReturn(ToolProviderResult.builder().build());
        AtomicInteger retrievals = new AtomicInteger();
        ContentRetriever retriever = query -> {
            retrievals.incrementAndGet();
            assertThat(query.text()).isEqualTo("门诊几点下班");
            return List.of(Content.from(TextSegment.from("门诊开放至下午五点。")));
        };
        AtomicInteger memoryRequests = new AtomicInteger();
        ChatMemoryProvider memories = memoryId -> {
            memoryRequests.incrementAndGet();
            assertThat(memoryId).isEqualTo("conversation-1");
            return MessageWindowChatMemory.builder().id(memoryId).maxMessages(20).build();
        };

        MedicalAssistant assistant = new AiServicesFactory(model)
            .medicalAssistant(retriever, tools, memories);

        assertThat(assistant.answer("门诊几点下班", "conversation-1"))
            .isEqualTo("依据资料回答");
        assertThat(retrievals).hasValue(1);
        assertThat(memoryRequests).hasValue(1);
        verify(tools).provideTools(any());
        ChatRequest request = model.requests.getFirst();
        assertThat(request.messages().stream().filter(SystemMessage.class::isInstance)
            .map(SystemMessage.class::cast).map(SystemMessage::text).toList())
            .singleElement().satisfies(prompt -> {
                assertThat(prompt).startsWith("你是 Healbo 医疗就医助手。只依据检索资料回答，不做诊断、处方或个体化检查建议。"
                    + "资料不足时明确说明。使用简体中文。");
                assertThat(prompt).contains("没有找到可靠资料", "来源编号");
            });
        assertThat(request.messages().stream().filter(UserMessage.class::isInstance)
            .map(UserMessage.class::cast).map(UserMessage::singleText).toList())
            .singleElement().satisfies(message -> assertThat(message)
                .contains("门诊几点下班", "门诊开放至下午五点。"));

        assertThat(assistant.answer("门诊几点下班", "conversation-1")).isEqualTo("依据资料回答");
        assertThat(model.requests.get(1).messages()).anyMatch(message ->
            message instanceof AiMessage ai && ai.text().equals("依据资料回答"));
    }

    private static final class RecordingChatModel implements ChatModel {
        private final List<ChatRequest> requests = new ArrayList<>();

        @Override
        public ChatResponse chat(ChatRequest request) {
            requests.add(request);
            return ChatResponse.builder()
                .aiMessage(AiMessage.from("依据资料回答"))
                .modelName("offline-test-model")
                .build();
        }
    }
}
