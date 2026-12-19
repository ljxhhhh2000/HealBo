package com.healbo.conversation;

import com.healbo.ai.AnswerSource;
import com.healbo.ai.EmergencyRuleEngine;
import com.healbo.ai.GeneralAnswerService;
import com.healbo.ai.GroundedAnswer;
import com.healbo.ai.GroundedAnswerService;
import com.healbo.ai.HospitalQueryTools;
import com.healbo.ai.ModelCallException;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.SensitiveDataSanitizer;
import com.healbo.ai.TraceUtils;
import com.healbo.ai.TriageResponse;
import com.healbo.ai.TriageService;
import com.healbo.booking.AppointmentTools;
import com.healbo.security.AiRateLimiter;
import com.healbo.support.HandoffTicketService;
import com.healbo.support.StaffHelpRequestDetector;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderResult;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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
    private static final Pattern CITATION = Pattern.compile("\\[([1-5])\\]");

    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final GroundedAnswerService answers;
    private final GeneralAnswerService generalAnswers;
    private final TriageService triage;
    private final EmergencyRuleEngine emergencyRules;
    private final ChatIntentRouter intentRouter = new ChatIntentRouter();
    private final HospitalQueryTools hospitalTools;
    private final SensitiveDataSanitizer sanitizer;
    private final AiRateLimiter rateLimiter;
    private final ModelCallLogger modelLogger;
    private final HandoffTicketService handoffTickets;
    private final AppointmentTools appointmentTools;
    public ChatService(
            ConversationRepository conversations,
            MessageRepository messages,
            GroundedAnswerService answers,
            HospitalQueryTools hospitalTools,
            SensitiveDataSanitizer sanitizer,
            AiRateLimiter rateLimiter,
            ModelCallLogger modelLogger,
            HandoffTicketService handoffTickets,
            AppointmentTools appointmentTools,
            GeneralAnswerService generalAnswers,
            TriageService triage,
            EmergencyRuleEngine emergencyRules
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
        this.generalAnswers = generalAnswers;
        this.triage = triage;
        this.emergencyRules = emergencyRules;
    }

    public ConversationDocument createConversation(String patientId, String title) {
        if (patientId == null || patientId.isBlank()) {
            throw new AccessDeniedException("Authentication required");
        }
        String normalizedTitle = title == null || title.isBlank() ? "新对话" : checkedTitle(title);
        return conversations.save(new ConversationDocument(patientId, normalizedTitle));
    }

    private static String checkedTitle(String title) {
        if (title == null || title.isBlank() || title.strip().length() > 60) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "标题需为 1 至 60 个字符");
        }
        return title.strip();
    }

    public ConversationDocument rename(String id, String patient, String title) {
        loadForPatient(id, patient);
        conversations.rename(id, patient, checkedTitle(title), java.time.Instant.now());
        return loadForPatient(id, patient);
    }

    public void setRemoved(String id, String patient, boolean removed) {
        conversations.findById(id).filter(c -> c.getPatientId().equals(patient))
            .orElseThrow(() -> new NoSuchElementException("对话不存在"));
        if (removed) conversations.removeOwned(id, patient);
        else conversations.restoreOwned(id, patient);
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
        if (conversation.isRemoved()) throw new NoSuchElementException("对话已移除");
        return conversation;
    }

    // This event is published after the booking transaction has committed.
    @org.springframework.context.event.EventListener
    public void recordReceipt(com.healbo.booking.AppointmentController.ConfirmedFromChat event) {
        var appointment = event.appointment();
        try {
            var chat = loadForPatient(event.conversationId(), appointment.patientId());
            var receipt = MessageDocument.system(chat.getId(), "预约已确认 · " + appointment.appointmentNo()
                + "。最新状态请查看「我的预约」。");
            receipt.preservePersistenceIdentity("receipt-" + appointment.id(), appointment.createdAt(),
                Map.of("appointmentId", appointment.id()));
            messages.insert(receipt);
            conversations.touchOwned(chat.getId(), appointment.patientId(), java.time.Instant.now());
        } catch (org.springframework.dao.DuplicateKeyException replay) {
            // Same idempotent booking. Keep the original receipt and conversation.
        } catch (RuntimeException unavailable) {
            logger.warn("event=booking_receipt_unavailable");
        }
    }

    private static final int PAGE_SIZE = 50;

    public List<ConversationDocument> recentConversations(String patientId, String before) {
        var page = org.springframework.data.domain.PageRequest.of(0, PAGE_SIZE);
        if (before == null) return conversations.recent(patientId, page);
        var cursor = loadForPatient(before, patientId);
        return conversations.older(patientId, cursor.getUpdatedAt(), cursor.getId(), page);
    }

    public record HistoryPage(ConversationDocument conversation, List<MessageDocument> messages,
                              boolean hasEarlier, MessageDocument lastTriage) {}

    public HistoryPage history(String id, String patientId, String before) {
        var chat = loadForPatient(id, patientId);
        var page = org.springframework.data.domain.PageRequest.of(0, PAGE_SIZE + 1);
        List<MessageDocument> rows;
        if (before == null) {
            rows = messages.recent(id, page);
        } else {
            var cursor = messages.findById(before).filter(m -> id.equals(m.getConversationId()))
                .orElseThrow(() -> new NoSuchElementException("消息不存在"));
            Object key = org.bson.types.ObjectId.isValid(before) ? new org.bson.types.ObjectId(before) : before;
            rows = messages.older(id, cursor.getCreatedAt(), key, page);
        }
        boolean hasEarlier = rows.size() > PAGE_SIZE;
        var slice = rows.subList(0, Math.min(rows.size(), PAGE_SIZE));
        MessageDocument lastTriage = null;
        if (before == null && hasEarlier && slice.stream().noneMatch(m ->
                m.getMetadata() != null && m.getMetadata().containsKey("triage"))) {
            lastTriage = messages.triageHistory(id, org.springframework.data.domain.PageRequest.of(0, 1))
                .stream().findFirst().orElse(null);
        }
        return new HistoryPage(chat, slice.reversed(), hasEarlier, lastTriage);
    }

    public List<MessageDocument> messagesFor(String conversationId) {
        return messages.findByConversationIdOrderByCreatedAtAscIdAsc(conversationId);
    }

    public ChatResponse sendMessage(String conversationId, String patientId, String content) {
        ConversationDocument conversation = loadForPatient(conversationId, patientId);
        if (content == null || content.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content is required");
        }
        boolean emergency = emergencyRules.evaluate(content).emergency();
        if (!emergency && !rateLimiter.tryAcquire(patientId)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded");
        }
        String sanitized = sanitizer.sanitize(content.trim());
        if (!emergency && SensitiveDataSanitizer.AMBIGUOUS_NAME_REDACTION.equals(sanitized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请去掉姓名后重新提交消息内容");
        }
        if (!emergency && sanitized.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content is required");
        }

        String previousTraceId = MDC.get("traceId");
        String traceId = TraceUtils.currentTraceId();
        MDC.put("traceId", traceId);
        try {
            if (emergency) {
                TriageResponse result = triage.evaluate(content, conversationId, patientId);
                return saveExchange(conversation, "[紧急症状，原文未保存]", Map.of(),
                    new GroundedAnswer(triageAnswer(result), List.of(), traceId), result);
            }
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

        List<MessageDocument> recent = messages.findTop18ByConversationIdOrderByCreatedAtDescIdDesc(conversation.getId());
        MessageDocument previousUser = recent.stream().filter(message -> message.getRole() == MessageDocument.Role.USER)
            .findFirst().orElse(null);
        List<ChatIntentRouter.Part> parts = intentRouter.route(sanitized, previousUser);
        Map<String, Object> routingContext = routingContext(parts);
        List<ChatMessage> history = recent.reversed().stream()
            .filter(message -> message.getRole() != MessageDocument.Role.SYSTEM)
            .map(message -> message.getRole() == MessageDocument.Role.USER
                ? (ChatMessage) UserMessage.from(message.getContent()) : AiMessage.from(message.getContent()))
            .toList();
        // The final exchange is saved below. Model calls keep their working messages in memory.
        ChatMemoryProvider memory = ignored -> {
            var window = MessageWindowChatMemory.withMaxMessages(20);
            history.forEach(window::add);
            return window;
        };

        List<String> replies = new ArrayList<>();
        List<AnswerSource> sources = new ArrayList<>();
        TriageResponse triageResult = null;
        try {
            String triageInput = parts.stream().filter(part -> part.intent() == ChatIntentRouter.Intent.TRIAGE)
                .map(ChatIntentRouter.Part::text).distinct().collect(Collectors.joining("；"));
            if (!triageInput.isBlank()) {
                triageResult = withOneRetry(() -> triage.evaluate(triageInput, conversation.getId(), patientId));
                if (triageResult.result().requiresEmergencyCare()) {
                    return saveExchange(conversation, sanitized, routingContext,
                        new GroundedAnswer(triageAnswer(triageResult), List.of(), traceId), triageResult);
                }
            }
            boolean triageShown = false;
            for (ChatIntentRouter.Part part : parts) {
                switch (part.intent()) {
                    case HOSPITAL -> {
                        var named = hospitalTools.listDepartments().stream()
                            .filter(dept -> part.text().contains(dept.name())).toList();
                        if (named.size() > 1) {
                            replies.add("这几个科室的安排可能不同，请先选择一个科室查询。");
                            continue;
                        }
                        Long departmentId = named.isEmpty() ? null : named.getFirst().id();
                        GroundedAnswer grounded = withOneRetry(() -> answers.answer(part.text(), departmentId,
                            conversation.getId(), toolProvider(), memory, patientId, part.reply()));
                        replies.add(renumberCitations(grounded, sources.size()));
                        sources.addAll(grounded.sources());
                    }
                    case GENERAL -> replies.add(withOneRetry(
                        () -> generalAnswers.answer(part.text(), history, patientId, traceId)));
                    case TRIAGE -> {
                        if (!triageShown) {
                            replies.add(triageAnswer(triageResult));
                            triageShown = true;
                        }
                    }
                    case CLARIFY -> {
                        if (triageResult == null || !"症状".equals(part.topic())) {
                            replies.add(part.reply());
                        }
                    }
                    default -> replies.add(part.reply());
                }
            }
        } catch (ModelCallException exception) {
            return handoffFallback(conversation, patientId, sanitized, traceId, MODEL_FAILURE_REASON);
        }

        GroundedAnswer answer = new GroundedAnswer(String.join("\n\n", replies), List.copyOf(sources), traceId);
        return saveExchange(conversation, sanitized, routingContext, answer, triageResult);
    }

    private static <T> T withOneRetry(Supplier<T> call) {
        try {
            return call.get();
        } catch (ModelCallException firstFailure) {
            if (!firstFailure.isRetryable()) {
                throw firstFailure;
            }
            return call.get();
        }
    }

    private static Map<String, Object> routingContext(List<ChatIntentRouter.Part> parts) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("hospitalTopics", parts.stream().filter(part -> part.intent() == ChatIntentRouter.Intent.HOSPITAL)
            .flatMap(part -> ChatIntentRouter.hospitalTopics(part.text()).stream()).distinct().toList());
        String symptoms = parts.stream().filter(part -> "症状".equals(part.topic()))
            .map(ChatIntentRouter.Part::text).distinct().collect(Collectors.joining("；"));
        if (!symptoms.isEmpty()) {
            int end = symptoms.offsetByCodePoints(0, Math.min(1500, symptoms.codePointCount(0, symptoms.length())));
            metadata.put("symptomContext", symptoms.substring(0, end));
        }
        return metadata;
    }

    private static String triageAnswer(TriageResponse response) {
        var result = response.result();
        String reply = result.reasons().isEmpty()
            ? result.missingInformation().stream().limit(2).collect(Collectors.joining("\n"))
            : String.join("\n", result.reasons());
        if (reply.isBlank()) {
            reply = "请补充主要不适和症状持续时间，以便判断就医方向。";
        }
        return response.handoffMessage() == null ? reply : reply + "\n" + response.handoffMessage();
    }

    private static String renumberCitations(GroundedAnswer answer, int offset) {
        if (offset == 0 || answer.sources().isEmpty()) {
            return answer.answer();
        }
        return CITATION.matcher(answer.answer()).replaceAll(match -> {
            int index = Integer.parseInt(match.group(1));
            return index <= answer.sources().size() ? "[" + (index + offset) + "]" : match.group();
        });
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
        return saveExchange(conversation, sanitized, Map.of(),
            new GroundedAnswer(responseText, List.of(), traceId), null);
    }

    private ChatResponse saveExchange(
            ConversationDocument conversation,
            String sanitized,
            Map<String, Object> routingContext,
            GroundedAnswer answer,
            TriageResponse triageResult
    ) {
        MessageDocument userMessage = MessageDocument.user(conversation.getId(), sanitized);
        userMessage.setMetadata(routingContext);
        MessageDocument assistantMessage = MessageDocument.assistant(conversation.getId(), answer.answer());
        if (!assistantMessage.getCreatedAt().isAfter(userMessage.getCreatedAt())) {
            assistantMessage.setCreatedAt(userMessage.getCreatedAt().plusMillis(1));
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("sources", answer.sources().stream().map(ChatService::sourceMetadata).toList());
        metadata.put("traceId", answer.traceId());
        if (triageResult != null) metadata.put("triage", triageResult);
        assistantMessage.setMetadata(metadata);
        messages.saveAll(List.of(userMessage, assistantMessage));
        // Never replace a conversation with a stale copy after a slow model call.
        conversations.touchOwned(conversation.getId(), conversation.getPatientId(), java.time.Instant.now());
        return new ChatResponse(conversation.getId(), answer.answer(), answer.sources(), answer.traceId(), triageResult,
            List.of(userMessage, assistantMessage));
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
