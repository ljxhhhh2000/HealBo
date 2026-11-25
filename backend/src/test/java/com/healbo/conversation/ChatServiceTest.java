package com.healbo.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healbo.ai.AnswerSource;
import com.healbo.ai.GroundedAnswer;
import com.healbo.ai.GroundedAnswerService;
import com.healbo.ai.HospitalQueryTools;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.SensitiveDataSanitizer;
import com.healbo.security.AiRateLimiter;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

class ChatServiceTest {
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final MessageRepository messages = mock(MessageRepository.class);
    private final GroundedAnswerService answers = mock(GroundedAnswerService.class);
    private final HospitalQueryTools hospitalTools = mock(HospitalQueryTools.class);
    private final AiRateLimiter rateLimiter = mock(AiRateLimiter.class);
    private final ModelCallLogger modelLogger = mock(ModelCallLogger.class);
    private final List<MessageDocument> persisted = new ArrayList<>();
    private final ChatService service = new ChatService(
        conversations, messages, answers, hospitalTools, new SensitiveDataSanitizer(),
        rateLimiter, modelLogger
    );

    @BeforeEach
    void setUp() {
        ConversationDocument conversation = new ConversationDocument("patient-current", "Conversation");
        ReflectionTestUtils.setField(conversation, "id", "c1");
        when(conversations.findById("c1")).thenReturn(Optional.of(conversation));
        when(conversations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(messages.findByConversationIdOrderByCreatedAtAscIdAsc("c1"))
            .thenAnswer(invocation -> persisted.stream().toList());
        when(messages.findTopByConversationIdAndRoleOrderByCreatedAtDescIdDesc("c1", MessageDocument.Role.ASSISTANT))
            .thenAnswer(invocation -> persisted.stream()
                .filter(message -> message.getRole() == MessageDocument.Role.ASSISTANT)
                .reduce((first, second) -> second));
        doAnswer(invocation -> {
            persisted.clear();
            return null;
        }).when(messages).deleteAllByConversationId("c1");
        when(messages.saveAll(any())).thenAnswer(invocation -> {
            List<MessageDocument> saved = invocation.getArgument(0);
            for (MessageDocument message : saved) {
                if (message.getId() == null) {
                    ReflectionTestUtils.setField(message, "id", "m" + java.util.UUID.randomUUID());
                }
                persisted.removeIf(existing -> existing.getId().equals(message.getId()));
                persisted.add(message);
            }
            return saved;
        });
        when(messages.save(any())).thenAnswer(invocation -> {
            MessageDocument message = invocation.getArgument(0);
            if (message.getId() == null) {
                ReflectionTestUtils.setField(message, "id", "fallback-assistant");
            }
            persisted.removeIf(existing -> existing.getId().equals(message.getId()));
            persisted.add(message);
            return message;
        });
        when(rateLimiter.tryAcquire("patient-current")).thenReturn(true);
    }

    @Test
    void createsConversationOnlyForAuthenticatedPatient() {
        ConversationDocument created = service.createConversation("patient-current", "  My chat  ");

        assertThat(created.getPatientId()).isEqualTo("patient-current");
        assertThat(created.getTitle()).isEqualTo("My chat");
        ArgumentCaptor<ConversationDocument> captured = ArgumentCaptor.forClass(ConversationDocument.class);
        verify(conversations).save(captured.capture());
        assertThat(captured.getValue().getPatientId()).isEqualTo("patient-current");
    }

    @Test
    void persistsSanitizedFallbackExchangeWithSourcesAndTraceMetadata() {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any()))
            .thenReturn(new GroundedAnswer("没有找到可靠资料，无法回答该问题。", List.of(), "trace-fallback"));

        ChatResponse response = service.sendMessage("c1", "patient-current", "手机13800138000，发烧两天");

        assertThat(response.conversationId()).isEqualTo("c1");
        assertThat(response.traceId()).isEqualTo("trace-fallback");
        assertThat(response.sources()).isEmpty();
        verify(answers).answer(eq("手机[手机号已隐藏]，发烧两天"), isNull(), eq("c1"), any(), any());
        assertThat(persisted).extracting(MessageDocument::getRole)
            .containsExactly(MessageDocument.Role.USER, MessageDocument.Role.ASSISTANT);
        assertThat(persisted.getFirst().getContent()).isEqualTo("手机[手机号已隐藏]，发烧两天");
        assertThat(persisted.get(1).getContent()).isEqualTo("没有找到可靠资料，无法回答该问题。");
        assertThat(persisted.get(1).getMetadata()).containsEntry("traceId", "trace-fallback");
        assertThat(persisted.get(1).getMetadata()).containsKey("sources");
    }

    @Test
    void usesPerCallHospitalToolProviderAndUpdatesLatestModelAssistantMetadata() {
        List<AnswerSource> sources = List.of(new AnswerSource("Guide", 2, "chunk-1"));
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any())).thenAnswer(invocation -> {
            Object memoryId = invocation.getArgument(2);
            ChatMemoryProvider provider = invocation.getArgument(4);
            var memory = provider.get(memoryId);
            memory.add(UserMessage.from((String) invocation.getArgument(0)));
            memory.add(AiMessage.from("model answer"));
            return new GroundedAnswer("model answer", sources, "trace-model");
        });

        ChatResponse response = service.sendMessage("c1", "patient-current", "Which department?");

        assertThat(response.answer()).isEqualTo("model answer");
        assertThat(response.sources()).isEqualTo(sources);
        ArgumentCaptor<ToolProvider> tools = ArgumentCaptor.forClass(ToolProvider.class);
        verify(answers).answer(eq("Which department?"), isNull(), eq("c1"), tools.capture(), any());
        var available = tools.getValue().provideTools(new ToolProviderRequest("c1", UserMessage.from("Which department?")));
        assertThat(available.toolSpecificationByName("listDepartments")).isNotNull();
        assertThat(available.toolExecutorByName("listDepartments")
            .execute(ToolExecutionRequest.builder().id("1").name("listDepartments").arguments("{}").build(), "c1"))
            .isNotNull();
        assertThat(persisted).hasSize(2);
        assertThat(persisted.get(1).getMetadata())
            .containsEntry("traceId", "trace-model")
            .containsEntry("sources", List.of(Map.of("title", "Guide", "version", 2, "chunkId", "chunk-1")));
    }

    @Test
    void rejectsRateLimitedRequestBeforeCallingModelOrPersisting() {
        when(rateLimiter.tryAcquire("patient-current")).thenReturn(false);

        assertThatThrownBy(() -> service.sendMessage("c1", "patient-current", "question"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(answers, never()).answer(anyString(), any(), any(), any(), any());
        assertThat(persisted).isEmpty();
    }

    @Test
    void returnsNotFoundForMissingConversation() {
        when(conversations.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.loadForPatient("missing", "patient-current"))
            .isInstanceOf(NoSuchElementException.class);
    }
}
