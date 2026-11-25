package com.healbo.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healbo.ai.AnswerSource;
import com.healbo.ai.GroundedAnswer;
import com.healbo.ai.GroundedAnswerService;
import com.healbo.ai.HospitalQueryTools;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.ModelCallException;
import com.healbo.ai.SensitiveDataSanitizer;
import com.healbo.security.AiRateLimiter;
import com.healbo.support.HandoffTicketService;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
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
    private final HandoffTicketService handoffTickets = mock(HandoffTicketService.class);
    private final List<MessageDocument> persisted = new ArrayList<>();
    private final ChatService service = new ChatService(
        conversations, messages, answers, hospitalTools, new SensitiveDataSanitizer(),
        rateLimiter, modelLogger, handoffTickets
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

    @AfterEach
    void clearTrace() {
        MDC.remove("traceId");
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
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current")))
            .thenReturn(new GroundedAnswer("没有找到可靠资料，无法回答该问题。", List.of(), "trace-fallback"));

        ChatResponse response = service.sendMessage("c1", "patient-current", "手机13800138000，发烧两天");

        assertThat(response.conversationId()).isEqualTo("c1");
        assertThat(response.traceId()).isEqualTo("trace-fallback");
        assertThat(response.sources()).isEmpty();
        verify(answers).answer(eq("手机[手机号已隐藏]，发烧两天"), isNull(), eq("c1"), any(), any(), eq("patient-current"));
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
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"))).thenAnswer(invocation -> {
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
        verify(answers).answer(eq("Which department?"), isNull(), eq("c1"), tools.capture(), any(), eq("patient-current"));
        var available = tools.getValue().provideTools(new ToolProviderRequest("c1", UserMessage.from("Which department?")));
        assertThat(available.toolSpecificationByName("listDepartments")).isNotNull();
        assertThat(available.toolExecutorByName("listDepartments")
            .execute(ToolExecutionRequest.builder().id("1").name("listDepartments").arguments("{}").build(), "c1"))
            .isNotNull();
        assertThat(persisted).hasSize(2);
        assertThat(persisted.get(1).getMetadata())
            .containsEntry("traceId", "trace-model")
            .containsEntry("sources", List.of(Map.of("title", "Guide", "version", 2, "chunkId", "chunk-1")));
        verify(modelLogger, never()).log(anyString(), any(), anyString(), anyLong(), anyBoolean(), anyInt());
        verify(modelLogger).logRequest(eq("patient-current"), anyString(), eq("CHAT"), anyLong(),
            eq("SUCCESS"));
    }

    @Test
    void retriesTransientModelFailureOnceAndReturnsSuccessfulAnswerWithoutTicket() {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current")))
            .thenThrow(new ModelCallException("provider unavailable"))
            .thenReturn(new GroundedAnswer("model answer", List.of(), "trace-retry"));

        ChatResponse response = service.sendMessage("c1", "patient-current", "question");

        assertThat(response.answer()).isEqualTo("model answer");
        verify(answers, times(2)).answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"));
        verifyNoInteractions(handoffTickets);
    }

    @Test
    void createsOneOpenTicketAfterSecondModelFailureAndReturnsSafeFallback() {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current")))
            .thenThrow(new ModelCallException("provider unavailable"));

        ChatResponse response = service.sendMessage("c1", "patient-current", "我的手机是13800138000");

        assertThat(response.answer()).contains("已记录人工协助工单", "不保证会有人工回复", "不保证响应时间")
            .doesNotContain("13800138000", "provider unavailable");
        verify(answers, times(2)).answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"));
        verify(handoffTickets).create("patient-current", "c1", "MODEL_FAILURE_AFTER_RETRY");
        verify(modelLogger).logRequest(eq("patient-current"), anyString(), eq("CHAT"), anyLong(),
            eq("FAILURE"));
        assertThat(persisted).extracting(MessageDocument::getRole)
            .containsExactly(MessageDocument.Role.USER, MessageDocument.Role.ASSISTANT);
        assertThat(persisted.getFirst().getContent()).doesNotContain("13800138000");
    }

    @Test
    void ticketStorageFailureDoesNotClaimTicketWasRecorded() {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current")))
            .thenThrow(new ModelCallException("provider unavailable"));
        when(handoffTickets.create("patient-current", "c1", "MODEL_FAILURE_AFTER_RETRY"))
            .thenThrow(new IllegalStateException("storage unavailable"));

        ChatResponse response = service.sendMessage("c1", "patient-current", "question");

        assertThat(response.answer()).contains("暂时无法记录人工协助工单", "不保证会有人工回复", "不保证响应时间")
            .doesNotContain("已记录", "storage unavailable");
    }

    @Test
    void explicitStaffHelpRequestCreatesTicketWithoutCallingModel() {
        MDC.put("traceId", "staff-help-trace");

        ChatResponse response = service.sendMessage("c1", "patient-current", "请帮我联系人工客服");

        assertThat(response.traceId()).isEqualTo("staff-help-trace");
        assertThat(response.answer()).contains("已记录人工协助工单", "不保证会有人工回复", "不保证响应时间");
        verifyNoInteractions(answers);
        verify(handoffTickets).create("patient-current", "c1", "EXPLICIT_STAFF_REQUEST");
        verify(modelLogger).logRequest(eq("patient-current"), eq("staff-help-trace"), eq("CHAT"),
            anyLong(), eq("HANDOFF"));
        assertThat(MDC.get("traceId")).isEqualTo("staff-help-trace");
    }

    @Test
    void doesNotRetryOrCreateTicketForNonModelFailure() {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current")))
            .thenThrow(new IllegalArgumentException("invalid request"));

        assertThatThrownBy(() -> service.sendMessage("c1", "patient-current", "question"))
            .isInstanceOf(IllegalArgumentException.class);
        verify(answers).answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"));
        verifyNoInteractions(handoffTickets);
    }

    @Test
    void rejectsRateLimitedRequestBeforeCallingModelOrPersisting() {
        when(rateLimiter.tryAcquire("patient-current")).thenReturn(false);

        assertThatThrownBy(() -> service.sendMessage("c1", "patient-current", "question"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(answers, never()).answer(anyString(), any(), any(), any(), any(), any());
        assertThat(persisted).isEmpty();
    }

    @Test
    void returnsNotFoundForMissingConversation() {
        when(conversations.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.loadForPatient("missing", "patient-current"))
            .isInstanceOf(NoSuchElementException.class);
    }
}
