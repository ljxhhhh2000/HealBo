package com.healbo.conversation;

import com.healbo.ai.AnswerSource;
import com.healbo.ai.GroundedAnswer;
import com.healbo.ai.GroundedAnswerService;
import com.healbo.ai.HospitalQueryTools;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.SensitiveDataSanitizer;
import com.healbo.security.AiRateLimiter;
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
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ChatService {
    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final GroundedAnswerService answers;
    private final HospitalQueryTools hospitalTools;
    private final SensitiveDataSanitizer sanitizer;
    private final AiRateLimiter rateLimiter;
    private final ModelCallLogger modelLogger;
    private final ChatMemoryProvider chatMemoryProvider;

    public ChatService(
            ConversationRepository conversations,
            MessageRepository messages,
            GroundedAnswerService answers,
            HospitalQueryTools hospitalTools,
            SensitiveDataSanitizer sanitizer,
            AiRateLimiter rateLimiter,
            ModelCallLogger modelLogger
    ) {
        this.conversations = conversations;
        this.messages = messages;
        this.answers = answers;
        this.hospitalTools = hospitalTools;
        this.sanitizer = sanitizer;
        this.rateLimiter = rateLimiter;
        this.modelLogger = modelLogger;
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
        if (sanitized.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content is required");
        }

        long startedAt = System.nanoTime();
        GroundedAnswer answer;
        try {
            answer = answers.answer(
                sanitized, null, conversationId, toolProvider(), chatMemoryProvider);
        } catch (RuntimeException exception) {
            modelLogger.log(patientId, null, "CHAT", elapsedMs(startedAt), false, 0);
            throw exception;
        }

        if (answer.sources().isEmpty()) {
            // Empty retrieval returns before AiServices touches chat memory, so this
            // fixed fallback exchange must be persisted explicitly.
            MessageDocument userMessage = MessageDocument.user(conversationId, sanitized);
            MessageDocument assistantMessage = MessageDocument.assistant(conversationId, answer.answer());
            if (!assistantMessage.getCreatedAt().isAfter(userMessage.getCreatedAt())) {
                assistantMessage.setCreatedAt(userMessage.getCreatedAt().plusMillis(1));
            }
            messages.saveAll(List.of(userMessage, assistantMessage));
        } else {
            modelLogger.log(patientId, answer.traceId(), "CHAT", elapsedMs(startedAt), true,
                answer.sources().size());
        }

        MessageDocument latestAssistant = messages
            .findTopByConversationIdAndRoleOrderByCreatedAtDescIdDesc(conversationId, MessageDocument.Role.ASSISTANT)
            .orElseThrow(() -> new IllegalStateException("Assistant message was not persisted"));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("sources", answer.sources().stream().map(ChatService::sourceMetadata).toList());
        metadata.put("traceId", answer.traceId());
        latestAssistant.setMetadata(metadata);
        messages.save(latestAssistant);
        conversation.touch();
        conversations.save(conversation);

        return new ChatResponse(conversationId, answer.answer(), answer.sources(), answer.traceId());
    }

    private ToolProvider toolProvider() {
        Map<ToolSpecification, ToolExecutor> executors = new LinkedHashMap<>();
        for (Method method : HospitalQueryTools.class.getDeclaredMethods()) {
            if (!method.isAnnotationPresent(Tool.class)) {
                continue;
            }
            ToolSpecification specification = ToolSpecifications.toolSpecificationFrom(method);
            executors.put(specification, new DefaultToolExecutor(hospitalTools, method));
        }
        return request -> ToolProviderResult.builder().addAll(executors).build();
    }

    private static Map<String, Object> sourceMetadata(AnswerSource source) {
        return Map.of("title", source.title(), "version", source.version(), "chunkId", source.chunkId());
    }

    private static long elapsedMs(long startedAt) {
        return (System.nanoTime() - startedAt) / 1_000_000;
    }
}
