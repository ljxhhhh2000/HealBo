package com.healbo.ai;

import com.healbo.knowledge.KnowledgeRetriever;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.service.tool.ToolProvider;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class GroundedAnswerService {
    private static final Logger logger = LoggerFactory.getLogger(GroundedAnswerService.class);
    private static final String PROMPT_VERSION = "healbo-grounded-v1";
    private static final String NO_SOURCES_ANSWER = "没有找到可靠资料，无法回答该问题。";

    private final KnowledgeRetriever retriever;
    private final AiServicesFactory factory;
    private final ModelCallLogger modelLogger;
    private final MedicalAnswerSafetyPolicy safetyPolicy;

    public GroundedAnswerService(
            KnowledgeRetriever retriever,
            AiServicesFactory factory,
            ModelCallLogger modelLogger,
            MedicalAnswerSafetyPolicy safetyPolicy
    ) {
        this.retriever = retriever;
        this.factory = factory;
        this.modelLogger = modelLogger;
        this.safetyPolicy = safetyPolicy;
    }

    public GroundedAnswer answer(
            String question,
            Long departmentId,
            Object memoryId,
            ToolProvider toolProvider,
            ChatMemoryProvider chatMemoryProvider
    ) {
        return answer(question, departmentId, memoryId, toolProvider, chatMemoryProvider, null);
    }

    public GroundedAnswer answer(
            String question,
            Long departmentId,
            Object memoryId,
            ToolProvider toolProvider,
            ChatMemoryProvider chatMemoryProvider,
            String userId
    ) {
        return answer(question, departmentId, memoryId, toolProvider, chatMemoryProvider, userId, NO_SOURCES_ANSWER);
    }

    public GroundedAnswer answer(
            String question,
            Long departmentId,
            Object memoryId,
            ToolProvider toolProvider,
            ChatMemoryProvider chatMemoryProvider,
            String userId,
            String noSourcesAnswer
    ) {
        String traceId = TraceUtils.currentTraceId();
        List<TextSegment> retrieved;
        try {
            retrieved = retriever.retrieve(question, departmentId, userId);
        } catch (ModelCallException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ModelCallException("Knowledge retrieval failed", exception);
        }
        if (retrieved.isEmpty()) {
            return new GroundedAnswer(noSourcesAnswer, List.of(), traceId);
        }

        ContentRetriever approvedContext = query -> retrieved.stream().map(Content::from).toList();
        MedicalAssistant assistant = factory.medicalAssistant(
            approvedContext, toolProvider, chatMemoryProvider);
        long startedAt = System.nanoTime();
        String answer;
        try {
            answer = assistant.answer(question, memoryId);
        } catch (RuntimeException exception) {
            modelLogger.log(userId, traceId, "CHAT", factory.modelName(), PROMPT_VERSION,
                elapsedMs(startedAt), false, retrieved.size(), null);
            throw new ModelCallException("Grounded model call failed", exception);
        }
        modelLogger.log(userId, traceId, "CHAT", factory.modelName(), PROMPT_VERSION,
            elapsedMs(startedAt), true, retrieved.size(), null);
        if (!safetyPolicy.isSafe(answer)) {
            logger.warn("event=medical_answer_rejected traceId={} policyVersion={}",
                traceId, MedicalAnswerSafetyPolicy.VERSION);
            return new GroundedAnswer(MedicalAnswerSafetyPolicy.FALLBACK, List.of(), traceId);
        }
        List<AnswerSource> answerSources;
        try {
            answerSources = sources(retrieved);
        } catch (RuntimeException exception) {
            throw new ModelCallException("Grounded source parsing failed", exception);
        }
        return new GroundedAnswer(answer, answerSources, traceId);
    }

    private static List<AnswerSource> sources(List<TextSegment> retrieved) {
        return retrieved.stream().map(segment -> new AnswerSource(
            segment.metadata().getString("title"),
            Integer.parseInt(segment.metadata().getString("version")),
            segment.metadata().getString("chunkId")
        )).toList();
    }

    private static long elapsedMs(long startedAt) {
        return (System.nanoTime() - startedAt) / 1_000_000;
    }
}
