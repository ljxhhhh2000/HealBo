package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.healbo.knowledge.KnowledgeRetriever;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.service.tool.ToolProvider;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

class GroundedAnswerServiceTest {
    private static final String PHONE = "13800138000";
    private static final String SENSITIVE_ANSWER = "致电 " + PHONE;

    private final KnowledgeRetriever retriever = mock(KnowledgeRetriever.class);
    private final AiServicesFactory factory = mock(AiServicesFactory.class);
    private final ChatMemoryProvider memoryProvider = mock(ChatMemoryProvider.class);
    private final MedicalAssistant assistant = mock(MedicalAssistant.class);
    private final ToolProvider tools = mock(ToolProvider.class);
    private final MedicalAnswerSafetyPolicy safetyPolicy = new MedicalAnswerSafetyPolicy();
    private final GroundedAnswerService service = new GroundedAnswerService(
        retriever, factory, new ModelCallLogger(), safetyPolicy
    );

    @Test
    void refusesToAnswerWithoutApprovedSources() {
        when(retriever.retrieve("医院几点下班", null, null)).thenReturn(List.of());

        GroundedAnswer answer = service.answer("医院几点下班", null, "c1", null, memoryProvider);

        assertThat(answer.answer()).contains("没有找到可靠资料");
        assertThat(answer.sources()).isEmpty();
        assertThat(UUID.fromString(answer.traceId())).isNotNull();
        verifyNoInteractions(factory, memoryProvider, assistant, tools);
    }

    @Test
    void answersWithApprovedContextAndReturnsTitleVersionAndChunkCitations() {
        List<TextSegment> retrieved = List.of(
            segment("门诊时间", 2, "10:2:0", "门诊开放至下午五点。"),
            segment("预约须知", 1, "20:1:0", "请提前预约。")
        );
        when(retriever.retrieve("几点下班", 7L, null)).thenReturn(retrieved);
        when(factory.medicalAssistant(any(), eq(tools), eq(memoryProvider))).thenReturn(assistant);
        when(assistant.answer("几点下班", "c1")).thenReturn("门诊开放至下午五点。[1][2]");

        GroundedAnswer answer = service.answer("几点下班", 7L, "c1", tools, memoryProvider);

        assertThat(answer.answer()).isEqualTo("门诊开放至下午五点。[1][2]");
        assertThat(answer.sources()).containsExactly(
            new AnswerSource("门诊时间", 2, "10:2:0"),
            new AnswerSource("预约须知", 1, "20:1:0")
        );
        assertThat(UUID.fromString(answer.traceId())).isNotNull();
        verify(assistant).answer("几点下班", "c1");

        ArgumentCaptor<ContentRetriever> context = ArgumentCaptor.forClass(ContentRetriever.class);
        verify(factory).medicalAssistant(context.capture(), eq(tools), eq(memoryProvider));
        assertThat(context.getValue().retrieve(Query.from("几点下班")))
            .extracting(value -> value.textSegment().text())
            .containsExactly("门诊开放至下午五点。", "请提前预约。");
        verify(retriever, times(1)).retrieve("几点下班", 7L, null);
    }

    @Test
    void unsafeModelAnswerReturnsFixedFallbackWithoutUnsafeTextOrCitations() {
        when(retriever.retrieve("我该怎么办", null, null)).thenReturn(List.of(
            segment("的就诊资料", 1, "10:1:0", "已审核内容")
        ));
        when(factory.medicalAssistant(any(), any(), any())).thenReturn(assistant);
        when(assistant.answer("我该怎么办", "c1"))
            .thenReturn("你患有肺炎，建议服用阿莫西林 500mg，并尽快做 CT。[1]");

        GroundedAnswer answer = service.answer("我该怎么办", null, "c1", null, memoryProvider);

        assertThat(answer.answer()).isEqualTo(MedicalAnswerSafetyPolicy.FALLBACK);
        assertThat(answer.answer()).doesNotContain("肺炎", "阿莫西林", "CT", "[1]");
        assertThat(answer.sources()).isEmpty();
    }

    @Test
    void reusesTraceIdAndLogsOnlyRedactedModelCallMetadata() {
        Logger logger = (Logger) LoggerFactory.getLogger(ModelCallLogger.class);
        Level originalLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.INFO);
        MDC.put("traceId", "known-trace");
        try {
            when(retriever.retrieve("我的手机是 " + PHONE, null, null)).thenReturn(List.of(
                segment("隐私测试资料", 1, "10:1:0", "资料中的手机号 " + PHONE)
            ));
            when(factory.medicalAssistant(any(), any(), any())).thenReturn(assistant);
            when(assistant.answer("我的手机是 " + PHONE, "c1")).thenReturn(SENSITIVE_ANSWER);

            GroundedAnswer answer = service.answer("我的手机是 " + PHONE, null, "c1", null, memoryProvider);

            assertThat(answer.traceId()).isEqualTo("known-trace");
            String log = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + right);
            assertThat(appender.list).hasSize(1);
            assertThat(log)
                .contains("event=model_call", "traceId=known-trace", "operation=CHAT", "outcome=SUCCESS", "sourceCount=1")
                .doesNotContain(PHONE, SENSITIVE_ANSWER, "我的手机是", "隐私测试资料", "资料中的手机号");
        } finally {
            MDC.remove("traceId");
            logger.detachAppender(appender);
            logger.setLevel(originalLevel);
            appender.stop();
        }
    }

    @Test
    void modelFailureDoesNotProduceAnUngroundedAnswerOrLeakPromptDetails() {
        Logger logger = (Logger) LoggerFactory.getLogger(ModelCallLogger.class);
        Level originalLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.INFO);
        try {
            String question = "我的手机是 " + PHONE;
            when(retriever.retrieve(question, null, null)).thenReturn(List.of(
                segment("有效资料", 1, "10:1:0", "已审核内容")
            ));
            when(factory.medicalAssistant(any(), any(), any())).thenReturn(assistant);
            when(assistant.answer(question, "c1"))
                .thenThrow(new IllegalStateException("provider failed for " + PHONE));

            assertThatThrownBy(() -> service.answer(question, null, "c1", null, memoryProvider))
                .isInstanceOf(ModelCallException.class)
                .hasCauseInstanceOf(IllegalStateException.class);

            String log = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + right);
            assertThat(log).contains("operation=CHAT", "outcome=FAILURE", "sourceCount=1")
                .doesNotContain(PHONE, question, "provider failed", "已审核内容");
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(originalLevel);
            appender.stop();
        }
    }

    @Test
    void answerCallProviderRetainsHistoryForSameMemoryIdAcrossServiceCalls() {
        RecordingChatModel model = new RecordingChatModel();
        GroundedAnswerService realService = new GroundedAnswerService(
            retriever, new AiServicesFactory(model), new ModelCallLogger(), safetyPolicy);
        Map<Object, MessageWindowChatMemory> memories = new HashMap<>();
        ChatMemoryProvider provider = memoryId -> memories.computeIfAbsent(memoryId,
            id -> MessageWindowChatMemory.builder().id(id).maxMessages(20).build());
        when(retriever.retrieve("第一问", 7L, null)).thenReturn(List.of(segment("资料", 1, "1:1:0", "有效资料")));
        when(retriever.retrieve("第二问", 7L, null)).thenReturn(List.of(segment("资料", 1, "1:1:0", "有效资料")));

        realService.answer("第一问", 7L, "same-conversation", null, provider);
        realService.answer("第二问", 7L, "same-conversation", null, provider);

        assertThat(memories).hasSize(1);
        assertThat(model.requests.get(1).messages()).anyMatch(message ->
            message instanceof UserMessage user && user.singleText().contains("第一问"));
        assertThat(model.requests.get(1).messages()).anyMatch(message ->
            message instanceof AiMessage ai && ai.text().equals("依据资料回答"));
    }

    private static final class RecordingChatModel implements ChatModel {
        private final List<ChatRequest> requests = new ArrayList<>();

        @Override
        public ChatResponse chat(ChatRequest request) {
            requests.add(request);
            return ChatResponse.builder().aiMessage(AiMessage.from("依据资料回答")).build();
        }
    }

    private static TextSegment segment(String title, int version, String chunkId, String text) {
        return TextSegment.from(text, Metadata.from(Map.of(
            "title", title,
            "version", Integer.toString(version),
            "chunkId", chunkId,
            "documentId", chunkId.substring(0, chunkId.indexOf(':')),
            "approvalStatus", "APPROVED"
        )));
    }
}
