package com.healbo.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healbo.ai.AiProperties;
import com.healbo.ai.AiServicesFactory;
import com.healbo.ai.GroundedAnswerService;
import com.healbo.ai.HospitalQueryTools;
import com.healbo.ai.MedicalAnswerSafetyPolicy;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.SensitiveDataSanitizer;
import com.healbo.booking.AppointmentTools;
import com.healbo.knowledge.KnowledgeChunkRepository;
import com.healbo.knowledge.KnowledgeDocumentRepository;
import com.healbo.knowledge.KnowledgeRetrievalProperties;
import com.healbo.knowledge.KnowledgeRetriever;
import com.healbo.knowledge.MilvusKnowledgeStore;
import com.healbo.security.AiRateLimiter;
import com.healbo.support.HandoffTicketService;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;

class ChatServiceEmbeddingFailureTest {
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final MessageRepository messages = mock(MessageRepository.class);
    private final EmbeddingModel model = mock(EmbeddingModel.class);
    private final MilvusKnowledgeStore store = mock(MilvusKnowledgeStore.class);
    private final AiServicesFactory factory = mock(AiServicesFactory.class);
    private final AiRateLimiter rateLimiter = mock(AiRateLimiter.class);
    private final HandoffTicketService handoffTickets = mock(HandoffTicketService.class);
    private final ChatService service = service();

    @BeforeEach
    void setUp() {
        ConversationDocument conversation = new ConversationDocument("patient-current", "Conversation");
        ReflectionTestUtils.setField(conversation, "id", "c1");
        when(conversations.findById("c1")).thenReturn(Optional.of(conversation));
        when(rateLimiter.tryAcquire("patient-current")).thenReturn(true);
        when(messages.findTopByConversationIdAndRoleOrderByCreatedAtDescIdDesc(
            "c1", MessageDocument.Role.ASSISTANT))
            .thenReturn(Optional.of(MessageDocument.assistant("c1", "persisted answer")));
        when(store.search(any(float[].class), eq(5), isNull())).thenReturn(List.of());
    }

    @AfterEach
    void clearTrace() {
        MDC.remove("traceId");
    }

    @Test
    void transientEmbeddingFailureUsesChatRetryAndRecoversWithoutTicket() {
        when(model.embed("question"))
            .thenThrow(transientEmbeddingFailure())
            .thenReturn(Response.from(Embedding.from(new float[] {0.1f, 0.2f})));

        ChatResponse response = service.sendMessage("c1", "patient-current", "question");

        assertThat(response.answer()).contains("没有找到可靠资料");
        verify(model, times(2)).embed("question");
        verifyNoInteractions(factory, handoffTickets);
    }

    @Test
    void secondTransientEmbeddingFailureCreatesOneTicketAndSafeFallback() {
        when(model.embed("question")).thenThrow(transientEmbeddingFailure());

        ChatResponse response = service.sendMessage("c1", "patient-current", "question");

        assertThat(response.answer()).contains("已记录人工协助工单", "不保证响应时间")
            .doesNotContain("embedding timed out");
        verify(model, times(2)).embed("question");
        verify(handoffTickets).create("patient-current", "c1", "MODEL_FAILURE_AFTER_RETRY");
        verifyNoInteractions(factory);
    }

    private static RuntimeException transientEmbeddingFailure() {
        return new RuntimeException(new SocketTimeoutException("embedding timed out"));
    }

    private ChatService service() {
        AiProperties properties = new AiProperties(
            "http://localhost", "offline-key", "offline-chat", "offline-embedding", 2, "localhost", 19530);
        KnowledgeRetriever retriever = new KnowledgeRetriever(
            model, store, mock(KnowledgeChunkRepository.class), mock(KnowledgeDocumentRepository.class),
            mock(ModelCallLogger.class), properties, new KnowledgeRetrievalProperties(0.65)
        );
        GroundedAnswerService answers = new GroundedAnswerService(retriever, factory,
            mock(ModelCallLogger.class), new MedicalAnswerSafetyPolicy());
        return new ChatService(
            conversations, messages, answers, mock(HospitalQueryTools.class), new SensitiveDataSanitizer(),
            rateLimiter, mock(ModelCallLogger.class), handoffTickets, mock(AppointmentTools.class)
        );
    }
}
