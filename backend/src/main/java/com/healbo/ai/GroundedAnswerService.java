package com.healbo.ai;

import com.healbo.knowledge.KnowledgeRetriever;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.service.tool.ToolProvider;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

@Service
public class GroundedAnswerService {
    private static final Logger logger = LoggerFactory.getLogger(GroundedAnswerService.class);
    private static final String PROMPT_VERSION = "healbo-grounded-v1";
    private static final String NO_SOURCES_ANSWER = "没有找到可靠资料，无法回答该问题。";

    private final KnowledgeRetriever retriever;
    private final AiServicesFactory factory;
    private final ChatMemoryProvider chatMemoryProvider;

    public GroundedAnswerService(
            KnowledgeRetriever retriever,
            AiServicesFactory factory,
            ChatMemoryProvider chatMemoryProvider
    ) {
        this.retriever = retriever;
        this.factory = factory;
        this.chatMemoryProvider = chatMemoryProvider;
    }

    public GroundedAnswer answer(
            String question,
            Long departmentId,
            Object memoryId,
            ToolProvider toolProvider
    ) {
        String traceId = currentTraceId();
        List<TextSegment> retrieved = retriever.retrieve(question, departmentId);
        if (retrieved.isEmpty()) {
            return new GroundedAnswer(NO_SOURCES_ANSWER, List.of(), traceId);
        }

        ContentRetriever approvedContext = query -> retrieved.stream().map(Content::from).toList();
        MedicalAssistant assistant = factory.medicalAssistant(
            approvedContext, toolProvider, chatMemoryProvider);
        long startedAt = System.nanoTime();
        try {
            String answer = assistant.answer(question, memoryId);
            logModelCall(traceId, retrieved.size(), startedAt, "SUCCESS");
            return new GroundedAnswer(answer, sources(retrieved), traceId);
        } catch (RuntimeException exception) {
            logModelCall(traceId, retrieved.size(), startedAt, "FAILURE");
            throw exception;
        }
    }

    private static List<GroundedAnswer.AnswerSource> sources(List<TextSegment> retrieved) {
        return retrieved.stream().map(segment -> new GroundedAnswer.AnswerSource(
            segment.metadata().getString("title"),
            Integer.parseInt(segment.metadata().getString("version")),
            segment.metadata().getString("chunkId")
        )).toList();
    }

    private static String currentTraceId() {
        String traceId = MDC.get("traceId");
        return traceId == null || traceId.isBlank() ? UUID.randomUUID().toString() : traceId;
    }

    private static void logModelCall(String traceId, int sourceCount, long startedAt, String outcome) {
        long latencyMs = (System.nanoTime() - startedAt) / 1_000_000;
        logger.info("model_call traceId={} operation=CHAT promptVersion={} sourceCount={} latencyMs={} outcome={}",
            traceId, PROMPT_VERSION, sourceCount, latencyMs, outcome);
    }
}
