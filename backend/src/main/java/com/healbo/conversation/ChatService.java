package com.healbo.conversation;

import com.healbo.ai.AnswerSource;
import com.healbo.ai.GroundedAnswer;
import com.healbo.ai.GroundedAnswerService;
import com.healbo.ai.HospitalQueryTools;
import com.healbo.ai.ModelCallException;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.SensitiveDataSanitizer;
import com.healbo.ai.TraceUtils;
import com.healbo.booking.AppointmentTools;
import com.healbo.security.AiRateLimiter;
import com.healbo.support.HandoffTicketService;
import com.healbo.support.StaffHelpRequestDetector;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderResult;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ChatService {
    private static final Logger logger = LoggerFactory.getLogger(ChatService.class);
    private static final String MODEL_FAILURE_REASON = "MODEL_FAILURE_AFTER_RETRY";
    private static final String STAFF_REQUEST_REASON = "EXPLICIT_STAFF_REQUEST";
    private static final String HANDOFF_RECORDED = "已记录人工协助工单，但不保证会有人工回复，也不保证响应时间。";
    private static final String HANDOFF_STORAGE_FAILED = "暂时无法记录人工协助工单，但不保证会有人工回复，也不保证响应时间。";
    private static final String MODEL_FALLBACK = "AI 服务暂时不可用。" + HANDOFF_RECORDED
        + "如症状紧急，请立即拨打 120 或前往急诊。";

    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final GroundedAnswerService answers;
    private final HospitalQueryTools hospitalTools;
    private final SensitiveDataSanitizer sanitizer;
    private final AiRateLimiter rateLimiter;
    private final ModelCallLogger modelLogger;
    private final HandoffTicketService handoffTickets;
    private final AppointmentTools appointmentTools;
    private final ChatMemoryProvider chatMemoryProvider;

    public ChatService(
            ConversationRepository conversations,
            MessageRepository messages,
            GroundedAnswerService answers,
            HospitalQueryTools hospitalTools,
            SensitiveDataSanitizer sanitizer,
            AiRateLimiter rateLimiter,
            ModelCallLogger modelLogger,
            HandoffTicketService handoffTickets,
            AppointmentTools appointmentTools
    ) {
        this.conversations = conversations;
        this.messages = messages;
        this.answers = answers;
        this.hospitalTools = hospitalTools;
        this.sanitizer = sanitizer;
        this.rateLimiter = rateLimiter;
        this.modelLogger = modelLogger;
        this.handoffTickets = handoffTickets;
        this.appointmentTools = appointmentTools;
        this.chatMemoryProvider = new ChatMemoryConfig()
            .chatMemoryProvider(new MongoChatMemoryStore(messages));
    }

    public ConversationDocument createConversation(String patientId, String title) {
        if (patientId == null || patientId.isBlank()) {
            throw new AccessDeniedException("Authentication required");
        }
        String normalizedTitle = title == null || title.isBlank() ? "新对话" : title.trim();
        return conversations.save(new ConversationDocument(patientId, normalizedTitle));
    }

    public List<ConversationDocument> listForPatient(String patientId) {
        if (patientId == null || patientId.isBlank()) {
            throw new AccessDeniedException("Authentication required");
        }
        return conversations.findByPatientIdOrderByUpdatedAtDescIdAsc(patientId);
    }

    public ConversationDocument loadForPatient(String conversationId, String patientId) {
        ConversationDocument conversation = conversations.findById(conversationId)
            .orElseThrow(() -> new NoSuchElementException("Conversation not found"));
        if (!conversation.getPatientId().equals(patientId)) {
            throw new AccessDeniedException("Access denied");
        }
        return conversation;
    }

    public List<MessageDocument> messagesFor(String conversationId) {
        return messages.findByConversationIdOrderByCreatedAtAscIdAsc(conversationId);
    }

    public ChatResponse sendMessage(String conversationId, String patientId, String content) {
        ConversationDocument conversation = loadForPatient(conversationId, patientId);
        if (!rateLimiter.tryAcquire(patientId)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded");
        }
        if (content == null || content.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content is required");
        }
        String sanitized = sanitizer.sanitize(content.trim());
        if (SensitiveDataSanitizer.AMBIGUOUS_NAME_REDACTION.equals(sanitized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请去掉姓名后重新提交消息内容");
        }
        if (sanitized.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content is required");
        }

        String previousTraceId = MDC.get("traceId");
        String traceId = TraceUtils.currentTraceId();
        MDC.put("traceId", traceId);
        try {
            return sendSanitizedMessage(conversation, patientId, sanitized, traceId);
        } finally {
            if (previousTraceId == null) {
                MDC.remove("traceId");
            } else {
                MDC.put("traceId", previousTraceId);
            }
        }
    }

    private ChatResponse sendSanitizedMessage(
            ConversationDocument conversation,
            String patientId,
            String sanitized,
            String traceId
    ) {
        if (StaffHelpRequestDetector.requestsStaffHelp(sanitized)) {
            modelLogger.logRequest(patientId, traceId, "CHAT", 0, "HANDOFF");
            return handoffFallback(conversation, patientId, sanitized, traceId, STAFF_REQUEST_REASON);
        }

        GroundedAnswer answer;
        try {
            answer = answerWithOneRetry(conversation.getId(), patientId, sanitized);
        } catch (ModelCallException exception) {
            return handoffFallback(conversation, patientId, sanitized, traceId, MODEL_FAILURE_REASON);
        }

        if (answer.sources().isEmpty()) {
            return persistFallback(conversation, sanitized, answer);
        }
        return completeResponse(conversation, answer);
    }

    private GroundedAnswer answerWithOneRetry(String conversationId, String patientId, String sanitized) {
        try {
            return answers.answer(sanitized, null, conversationId, toolProvider(), chatMemoryProvider, patientId);
        } catch (ModelCallException firstFailure) {
            if (!firstFailure.isRetryable()) {
                throw firstFailure;
            }
            try {
                return answers.answer(sanitized, null, conversationId, toolProvider(), chatMemoryProvider, patientId);
            } catch (ModelCallException secondFailure) {
                throw secondFailure;
            }
        }
    }

    private ChatResponse handoffFallback(
            ConversationDocument conversation,
            String patientId,
            String sanitized,
            String traceId,
            String reason
    ) {
        String responseText;
        try {
            handoffTickets.create(patientId, conversation.getId(), reason);
            responseText = reason.equals(MODEL_FAILURE_REASON) ? MODEL_FALLBACK : HANDOFF_RECORDED;
        } catch (RuntimeException exception) {
            logger.warn("handoff_ticket_failed traceId={} operation=CHAT", safeTrace(traceId));
            responseText = HANDOFF_STORAGE_FAILED;
        }
        return persistFallback(conversation, sanitized,
            new GroundedAnswer(responseText, List.of(), traceId));
    }

    private ChatResponse persistFallback(
            ConversationDocument conversation,
            String sanitized,
            GroundedAnswer answer
    ) {
        MessageDocument userMessage = MessageDocument.user(conversation.getId(), sanitized);
        MessageDocument assistantMessage = MessageDocument.assistant(conversation.getId(), answer.answer());
        if (!assistantMessage.getCreatedAt().isAfter(userMessage.getCreatedAt())) {
            assistantMessage.setCreatedAt(userMessage.getCreatedAt().plusMillis(1));
        }
        messages.saveAll(List.of(userMessage, assistantMessage));
        return completeResponse(conversation, answer);
    }

    private ChatResponse completeResponse(ConversationDocument conversation, GroundedAnswer answer) {
        MessageDocument latestAssistant = messages
            .findTopByConversationIdAndRoleOrderByCreatedAtDescIdDesc(
                conversation.getId(), MessageDocument.Role.ASSISTANT)
            .orElseThrow(() -> new IllegalStateException("Assistant message was not persisted"));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("sources", answer.sources().stream().map(ChatService::sourceMetadata).toList());
        metadata.put("traceId", answer.traceId());
        latestAssistant.setMetadata(metadata);
        messages.save(latestAssistant);
        conversation.touch();
        conversations.save(conversation);
        return new ChatResponse(conversation.getId(), answer.answer(), answer.sources(), answer.traceId());
    }

    private ToolProvider toolProvider() {
        Map<ToolSpecification, ToolExecutor> executors = new LinkedHashMap<>();
        addToolExecutors(executors, hospitalTools, HospitalQueryTools.class);
        addToolExecutors(executors, appointmentTools, AppointmentTools.class);
        return request -> ToolProviderResult.builder().addAll(executors).build();
    }

    private static void addToolExecutors(
            Map<ToolSpecification, ToolExecutor> executors,
            Object tools,
            Class<?> toolsType
    ) {
        for (Method method : toolsType.getDeclaredMethods()) {
            if (!method.isAnnotationPresent(Tool.class)) {
                continue;
            }
            ToolSpecification specification = ToolSpecifications.toolSpecificationFrom(method);
            executors.put(specification, new DefaultToolExecutor(tools, method));
        }
    }

    private static Map<String, Object> sourceMetadata(AnswerSource source) {
        return Map.of("title", source.title(), "version", source.version(), "chunkId", source.chunkId());
    }

    private static String safeTrace(String traceId) {
        return traceId == null ? "unknown" : traceId.replaceAll("[^A-Za-z0-9._:-]", "_");
    }
}
