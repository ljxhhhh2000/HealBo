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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healbo.ai.AnswerSource;
import com.healbo.ai.AiServicesFactory;
import com.healbo.ai.EmergencyRuleEngine;
import com.healbo.ai.GeneralAnswerService;
import com.healbo.ai.GroundedAnswer;
import com.healbo.ai.GroundedAnswerService;
import com.healbo.ai.HospitalQueryTools;
import com.healbo.ai.MedicalAssistant;
import com.healbo.ai.MedicalAnswerSafetyPolicy;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.ModelCallException;
import com.healbo.ai.SensitiveDataSanitizer;
import com.healbo.ai.TriageResponse;
import com.healbo.ai.TriageResult;
import com.healbo.ai.TriageService;
import com.healbo.booking.AppointmentTools;
import com.healbo.knowledge.KnowledgeRetriever;
import com.healbo.security.AiRateLimiter;
import com.healbo.support.HandoffTicketService;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.service.output.OutputParsingException;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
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
    private final AppointmentTools appointmentTools = mock(AppointmentTools.class);
    private final GeneralAnswerService generalAnswers = mock(GeneralAnswerService.class);
    private final TriageService triage = mock(TriageService.class);
    private final List<MessageDocument> persisted = new ArrayList<>();
    private final ChatService service = new ChatService(
        conversations, messages, answers, hospitalTools, new SensitiveDataSanitizer(),
        rateLimiter, modelLogger, handoffTickets, appointmentTools, generalAnswers, triage, new EmergencyRuleEngine()
    );

    @BeforeEach
    void setUp() {
        ConversationDocument conversation = new ConversationDocument("patient-current", "Conversation");
        ReflectionTestUtils.setField(conversation, "id", "c1");
        when(conversations.findById("c1")).thenReturn(Optional.of(conversation));
        when(conversations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(messages.findTop18ByConversationIdOrderByCreatedAtDescIdDesc("c1"))
            .thenAnswer(invocation -> List.copyOf(persisted.reversed()));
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
        when(rateLimiter.tryAcquire("patient-current")).thenReturn(true);
    }

    @AfterEach
    void clearTrace() {
        MDC.remove("traceId");
    }

    @Test
    void removedConversationCannotBeReadOrUsedAndOtherPatientsCannotRestoreIt() {
        var removed = new ConversationDocument("patient-current", "Private");
        ReflectionTestUtils.setField(removed, "removed", true);
        when(conversations.findById("removed")).thenReturn(java.util.Optional.of(removed));
        org.junit.jupiter.api.Assertions.assertThrows(java.util.NoSuchElementException.class,
            () -> service.sendMessage("removed", "patient-current", "你好"));
        org.junit.jupiter.api.Assertions.assertThrows(java.util.NoSuchElementException.class,
            () -> service.setRemoved("removed", "another", false));
        service.setRemoved("removed", "patient-current", false);
        verify(conversations).restoreOwned("removed", "patient-current");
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
        MDC.put("traceId", "trace-fallback");
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString()))
            .thenReturn(new GroundedAnswer("没有找到可靠资料，无法回答该问题。", List.of(), "trace-fallback"));

        ChatResponse response = service.sendMessage("c1", "patient-current", "本院挂号时间，手机13800138000");

        assertThat(response.conversationId()).isEqualTo("c1");
        assertThat(response.traceId()).isEqualTo("trace-fallback");
        assertThat(response.sources()).isEmpty();
        verify(answers).answer(eq("本院挂号时间,手机[手机号已隐藏]"), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString());
        assertThat(persisted).extracting(MessageDocument::getRole)
            .containsExactly(MessageDocument.Role.USER, MessageDocument.Role.ASSISTANT);
        assertThat(persisted.getFirst().getContent()).isEqualTo("本院挂号时间，手机[手机号已隐藏]");
        assertThat(persisted.get(1).getContent()).isEqualTo("没有找到可靠资料，无法回答该问题。");
        assertThat(persisted.get(1).getMetadata()).containsEntry("traceId", "trace-fallback");
        assertThat(persisted.get(1).getMetadata()).containsKey("sources");
    }

    @Test
    void ambiguousNameIntroductionRequiresResubmissionBeforeModelOrPersistence() {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString()))
            .thenReturn(new GroundedAnswer("没有找到可靠资料。", List.of(), "trace-ambiguous"));

        assertThatThrownBy(() -> service.sendMessage("c1", "patient-current", "我叫张三皮肤痒"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> {
                ResponseStatusException status = (ResponseStatusException) exception;
                assertThat(status.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(status.getReason()).isEqualTo("请去掉姓名后重新提交消息内容");
            });

        verifyNoInteractions(answers, messages, modelLogger, handoffTickets);
    }

    @Test
    void usesPerCallHospitalToolProviderAndUpdatesLatestModelAssistantMetadata() {
        MDC.put("traceId", "trace-model");
        List<AnswerSource> sources = List.of(new AnswerSource("Guide", 2, "chunk-1"));
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString())).thenAnswer(invocation -> {
            Object memoryId = invocation.getArgument(2);
            ChatMemoryProvider provider = invocation.getArgument(4);
            var memory = provider.get(memoryId);
            memory.add(UserMessage.from((String) invocation.getArgument(0)));
            memory.add(AiMessage.from("model answer"));
            return new GroundedAnswer("model answer", sources, "trace-model");
        });

        ChatResponse response = service.sendMessage("c1", "patient-current", "本院挂号时间");

        assertThat(response.answer()).isEqualTo("model answer");
        assertThat(response.sources()).isEqualTo(sources);
        ArgumentCaptor<ToolProvider> tools = ArgumentCaptor.forClass(ToolProvider.class);
        verify(answers).answer(eq("本院挂号时间"), isNull(), eq("c1"), tools.capture(), any(), eq("patient-current"), anyString());
        var available = tools.getValue().provideTools(new ToolProviderRequest("c1", UserMessage.from("本院挂号时间")));
        assertThat(available.toolSpecificationByName("listDepartments")).isNotNull();
        assertThat(available.toolSpecificationByName("querySchedules")).isNotNull();
        assertThat(available.toolSpecificationByName("createAppointmentDraft")).isNotNull();
        assertThat(available.toolSpecificationByName("submitConfirmedAppointment")).isNull();
        assertThat(available.toolSpecificationByName("cancelConfirmedAppointment")).isNull();
        assertThat(available.toolExecutorByName("submitConfirmedAppointment")).isNull();
        assertThat(available.toolExecutorByName("cancelConfirmedAppointment")).isNull();
        assertThat(available.toolExecutorByName("listDepartments")
            .execute(ToolExecutionRequest.builder().id("1").name("listDepartments").arguments("{}").build(), "c1"))
            .isNotNull();
        assertThat(persisted).hasSize(2);
        assertThat(persisted.get(1).getMetadata())
            .containsEntry("traceId", "trace-model")
            .containsEntry("sources", List.of(Map.of("title", "Guide", "version", 2, "chunkId", "chunk-1")));
        verify(modelLogger, never()).log(anyString(), any(), anyString(), anyLong(), anyBoolean(), anyInt());
        verify(modelLogger, never()).logRequest(anyString(), any(), anyString(), anyLong(), anyString());
    }

    @Test
    void retriesTransientModelFailureOnceAndReturnsSuccessfulAnswerWithoutTicket() {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString()))
            .thenThrow(new ModelCallException("provider unavailable", new java.net.SocketTimeoutException("timed out")))
            .thenReturn(new GroundedAnswer("model answer", List.of(), "trace-retry"));

        ChatResponse response = service.sendMessage("c1", "patient-current", "本院挂号时间");

        assertThat(response.answer()).isEqualTo("model answer");
        verify(answers, times(2)).answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString());
        verifyNoInteractions(handoffTickets);
    }

    @Test
    void createsOneOpenTicketAfterSecondModelFailureAndReturnsSafeFallback() {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString()))
            .thenThrow(new ModelCallException("provider unavailable", new java.net.SocketTimeoutException("timed out")));

        ChatResponse response = service.sendMessage("c1", "patient-current", "本院挂号时间，手机13800138000");

        assertThat(response.answer()).contains("已记录人工协助工单", "不保证会有人工回复", "不保证响应时间")
            .doesNotContain("13800138000", "provider unavailable");
        verify(answers, times(2)).answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString());
        verify(handoffTickets).create("patient-current", "c1", "MODEL_FAILURE_AFTER_RETRY");
        verify(modelLogger, never()).logRequest(anyString(), any(), anyString(), anyLong(), anyString());
        assertThat(persisted).extracting(MessageDocument::getRole)
            .containsExactly(MessageDocument.Role.USER, MessageDocument.Role.ASSISTANT);
        assertThat(persisted.getFirst().getContent()).doesNotContain("13800138000");
    }

    @ParameterizedTest
    @MethodSource("nonTransientFailures")
    void nonTransientModelFailureCreatesOneTicketWithoutRetry(String category, RuntimeException cause) {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString()))
            .thenThrow(new ModelCallException(category + " failed", cause));

        ChatResponse response = service.sendMessage("c1", "patient-current", "本院挂号时间");

        assertThat(response.answer()).contains("已记录人工协助工单", "不保证响应时间")
            .doesNotContain(category + " failed");
        verify(answers).answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString());
        verify(handoffTickets).create("patient-current", "c1", "MODEL_FAILURE_AFTER_RETRY");
    }

    private static Stream<Arguments> nonTransientFailures() {
        return Stream.of(
            Arguments.of("parsing", new OutputParsingException(
                "invalid model output", new IOException("read failed"))),
            Arguments.of("parsing", new NumberFormatException("invalid version")),
            Arguments.of("tool", new IllegalStateException("tool execution failed")),
            Arguments.of("memory", new IllegalStateException("memory unavailable")),
            Arguments.of("validation", new IllegalArgumentException("invalid model output"))
        );
    }

    @Test
    void malformedSourceVersionDoesNotRetryModelOrLogModelFailure() {
        KnowledgeRetriever retriever = mock(KnowledgeRetriever.class);
        AiServicesFactory factory = mock(AiServicesFactory.class);
        MedicalAssistant assistant = mock(MedicalAssistant.class);
        GroundedAnswerService groundedAnswers = new GroundedAnswerService(retriever, factory, modelLogger,
            new MedicalAnswerSafetyPolicy());
        ChatService groundedChat = new ChatService(
            conversations, messages, groundedAnswers, hospitalTools, new SensitiveDataSanitizer(),
            rateLimiter, modelLogger, handoffTickets, appointmentTools, generalAnswers, triage, new EmergencyRuleEngine()
        );
        TextSegment malformed = TextSegment.from("approved content", Metadata.from(Map.of(
            "title", "Guide", "version", "not-a-number", "chunkId", "10:1:0"
        )));
        when(retriever.retrieve("本院挂号时间", null, "patient-current")).thenReturn(List.of(malformed));
        when(factory.medicalAssistant(any(), any(), any())).thenReturn(assistant);
        when(factory.modelName()).thenReturn("offline-chat");
        when(assistant.answer("本院挂号时间", "c1")).thenReturn("model answer");

        ChatResponse response = groundedChat.sendMessage("c1", "patient-current", "本院挂号时间");

        assertThat(response.answer()).contains("已记录人工协助工单", "不保证响应时间");
        verify(assistant).answer("本院挂号时间", "c1");
        verify(handoffTickets).create("patient-current", "c1", "MODEL_FAILURE_AFTER_RETRY");
        verify(modelLogger).log(eq("patient-current"), anyString(), eq("CHAT"), eq("offline-chat"),
            eq("healbo-grounded-v1"), anyLong(), eq(true), eq(1), isNull());
        verify(modelLogger, never()).log(anyString(), any(), anyString(), anyString(), anyString(),
            anyLong(), eq(false), anyInt(), any());
        verify(modelLogger, never()).logRequest(anyString(), any(), anyString(), anyLong(), anyString());
    }

    @Test
    void ticketStorageFailureDoesNotClaimTicketWasRecorded() {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString()))
            .thenThrow(new ModelCallException("provider unavailable", new java.net.SocketTimeoutException("timed out")));
        when(handoffTickets.create("patient-current", "c1", "MODEL_FAILURE_AFTER_RETRY"))
            .thenThrow(new IllegalStateException("storage unavailable"));

        ChatResponse response = service.sendMessage("c1", "patient-current", "本院挂号时间");

        assertThat(response.answer()).contains("暂时无法记录人工协助工单", "不保证会有人工回复", "不保证响应时间")
            .doesNotContain("已记录", "storage unavailable");
    }

    @ParameterizedTest
    @ValueSource(strings = {"请帮我联系人工客服", "我需要人工帮助", "转人工"})
    void explicitStaffHelpRequestCreatesTicketWithoutCallingModel(String message) {
        MDC.put("traceId", "staff-help-trace");

        ChatResponse response = service.sendMessage("c1", "patient-current", message);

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
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString()))
            .thenThrow(new IllegalArgumentException("invalid request"));

        assertThatThrownBy(() -> service.sendMessage("c1", "patient-current", "本院挂号时间"))
            .isInstanceOf(IllegalArgumentException.class);
        verify(answers).answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString());
        verifyNoInteractions(handoffTickets);
    }

    @Test
    void rejectsRateLimitedRequestBeforeCallingModelOrPersisting() {
        when(rateLimiter.tryAcquire("patient-current")).thenReturn(false);

        assertThatThrownBy(() -> service.sendMessage("c1", "patient-current", "本院挂号时间"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(answers, never()).answer(anyString(), any(), any(), any(), any(), any(), any());
        assertThat(persisted).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"你好", "请给我写一篇游戏攻略", "Healbo 怎么使用"})
    void fixedRepliesUseNoModelAndNoTriage(String content) {
        ChatResponse response = service.sendMessage("c1", "patient-current", content);

        assertThat(response.answer()).isNotBlank();
        assertThat(response.triage()).isNull();
        assertThat(persisted).hasSize(2);
        verifyNoInteractions(answers, generalAnswers, triage, handoffTickets);
    }

    @Test
    void generalQuestionCallsOnlyGeneralModel() {
        when(generalAnswers.answer(eq("预约挂号是什么意思"), any(), eq("patient-current"), anyString()))
            .thenReturn("提前选择并预约门诊号源。");

        ChatResponse response = service.sendMessage("c1", "patient-current", "预约挂号是什么意思？");

        assertThat(response.answer()).isEqualTo("提前选择并预约门诊号源。");
        assertThat(response.sources()).isEmpty();
        verify(generalAnswers).answer(eq("预约挂号是什么意思"), any(), eq("patient-current"), anyString());
        verifyNoInteractions(answers, triage, handoffTickets);
    }

    @Test
    void hospitalMissReturnsSpecificReplyAndFollowUpKeepsHospitalTopic() {
        when(answers.answer(anyString(), isNull(), eq("c1"), any(), any(), eq("patient-current"), anyString()))
            .thenAnswer(call -> new GroundedAnswer(call.getArgument(6), List.of(), ""));
        service.sendMessage("c1", "patient-current", "这家医院工作日能挂号吗？");
        ChatResponse followUp = service.sendMessage("c1", "patient-current", "那周末呢？");

        assertThat(followUp.answer()).isEqualTo("暂时查不到本院周末挂号安排");
        verify(answers).answer(eq("本院周末门诊挂号安排是什么？"), isNull(), eq("c1"), any(), any(),
            eq("patient-current"), eq("暂时查不到本院周末挂号安排"));
        assertThat(persisted.get(2).getContent()).isEqualTo("那周末呢？");
        verifyNoInteractions(generalAnswers, triage, handoffTickets);
    }

    @Test
    void mixedQuestionSavesOneExchangeAndKeepsLocalMissSeparate() {
        when(generalAnswers.answer(eq("什么是预约挂号"), any(), eq("patient-current"), anyString()))
            .thenReturn("提前预约门诊号源。");
        when(answers.answer(eq("本院能提前几天预约"), isNull(), eq("c1"), any(), any(),
                eq("patient-current"), eq("暂时查不到本院可提前预约的天数")))
            .thenAnswer(call -> new GroundedAnswer(call.getArgument(6), List.of(), ""));

        ChatResponse response = service.sendMessage("c1", "patient-current",
            "什么是预约挂号？本院能提前几天预约？");

        assertThat(response.answer()).isEqualTo("提前预约门诊号源。\n\n暂时查不到本院可提前预约的天数");
        assertThat(persisted).hasSize(2);
        verifyNoInteractions(triage, handoffTickets);
    }

    @Test
    void detailedSymptomsActivelyTriggerOneTriage() {
        var result = new TriageResult(List.of(3L), "ROUTINE", List.of("建议优先考虑内科"), List.of(), 0.9, false);
        when(triage.evaluate(anyString(), eq("c1"), eq("patient-current"))).thenReturn(new TriageResponse(result, null));

        ChatResponse response = service.sendMessage("c1", "patient-current", "我咳嗽三天了，还伴有发热");

        assertThat(response.triage().result()).isEqualTo(result);
        assertThat(response.answer()).contains("内科");
        verify(triage).evaluate(anyString(), eq("c1"), eq("patient-current"));
        verifyNoInteractions(answers, generalAnswers);
    }

    @Test
    void asksForSymptomsBeforeTriageAndUsesTheNextAnswer() {
        ChatResponse clarification = service.sendMessage("c1", "patient-current", "我不舒服，应该挂什么科");
        assertThat(clarification.answer()).contains("主要哪里不舒服", "持续多久");
        verifyNoInteractions(triage, answers, generalAnswers);

        var result = new TriageResult(List.of(3L), "ROUTINE", List.of("建议优先考虑内科"), List.of(), 0.9, false);
        when(triage.evaluate(anyString(), eq("c1"), eq("patient-current"))).thenReturn(new TriageResponse(result, null));
        ChatResponse response = service.sendMessage("c1", "patient-current", "咳嗽三天了");

        assertThat(response.triage().result()).isEqualTo(result);
        verify(triage).evaluate(anyString(), eq("c1"), eq("patient-current"));
    }

    @Test
    void emergencyBypassesRateLimitAndOtherAnswerPaths() {
        var result = new TriageResult(List.of(), "EMERGENCY", List.of("请立即前往急诊"), List.of(), 1, true);
        String symptoms = "我胸痛并且呼吸困难";
        when(triage.evaluate(symptoms, "c1", "patient-current")).thenReturn(new TriageResponse(result, null));

        ChatResponse response = service.sendMessage("c1", "patient-current", symptoms);

        assertThat(response.triage().result().requiresEmergencyCare()).isTrue();
        assertThat(persisted.getFirst().getContent()).isEqualTo("[紧急症状，原文未保存]");
        verifyNoInteractions(answers, generalAnswers, rateLimiter);
    }

    @Test
    void returnsNotFoundForMissingConversation() {
        when(conversations.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.loadForPatient("missing", "patient-current"))
            .isInstanceOf(NoSuchElementException.class);
    }
}
