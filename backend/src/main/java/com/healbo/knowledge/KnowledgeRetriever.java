package com.healbo.knowledge;

import com.healbo.ai.AiProperties;
import com.healbo.ai.ModelCallException;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.TraceUtils;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class KnowledgeRetriever implements ContentRetriever {
    private static final int TOP_K = 5;
    private static final String PROMPT_VERSION = "healbo-embedding-v1";

    private final EmbeddingModel model;
    private final MilvusKnowledgeStore store;
    private final KnowledgeChunkRepository chunks;
    private final KnowledgeDocumentRepository documents;
    private final ModelCallLogger modelLogger;
    private final AiProperties properties;
    private final KnowledgeRetrievalProperties retrievalProperties;

    public KnowledgeRetriever(
            EmbeddingModel model,
            @Lazy MilvusKnowledgeStore store,
            KnowledgeChunkRepository chunks,
            KnowledgeDocumentRepository documents,
            ModelCallLogger modelLogger,
            AiProperties properties,
            KnowledgeRetrievalProperties retrievalProperties
    ) {
        this.model = model;
        this.store = store;
        this.chunks = chunks;
        this.documents = documents;
        this.modelLogger = modelLogger;
        this.properties = properties;
        this.retrievalProperties = retrievalProperties;
    }

    public List<TextSegment> retrieve(String question) {
        return retrieve(question, null, null);
    }

    public List<TextSegment> retrieve(String question, Long departmentId) {
        return retrieve(question, departmentId, null);
    }

    public List<TextSegment> retrieve(String question, Long departmentId, String userId) {
        Objects.requireNonNull(question, "question");
        String traceId = TraceUtils.currentTraceId();
        long startedAt = System.nanoTime();
        Response<Embedding> response;
        try {
            String instruction = properties.embeddingQueryInstruction();
            String embeddingInput = StringUtils.hasText(instruction)
                ? "Instruct: " + instruction + "\nQuery:" + question
                : question;
            response = model.embed(embeddingInput);
        } catch (RuntimeException exception) {
            modelLogger.log(userId, traceId, "EMBED", properties.embeddingModel(), PROMPT_VERSION,
                elapsedMs(startedAt), false, 0, null);
            throw new ModelCallException("Embedding model call failed", exception);
        }
        modelLogger.log(userId, traceId, "EMBED", properties.embeddingModel(), PROMPT_VERSION,
            elapsedMs(startedAt), true, 0, tokenUsage(response));
        float[] vector = response.content().vector();
        List<MilvusKnowledgeStore.VectorMatch> matches = store.search(vector, TOP_K, departmentId).stream()
            .filter(match -> Double.isFinite(match.score())
                && match.score() >= retrievalProperties.minimumSimilarity())
            .toList();
        if (matches.isEmpty()) {
            return List.of();
        }

        List<String> chunkIds = matches.stream()
            .map(MilvusKnowledgeStore.VectorMatch::chunkId)
            .distinct()
            .toList();
        Map<String, KnowledgeChunk> chunksById = chunks.findByMilvusIdIn(chunkIds).stream()
            .collect(Collectors.toMap(KnowledgeChunk::getMilvusId, Function.identity()));
        Collection<Long> documentIds = chunksById.values().stream()
            .map(KnowledgeChunk::getDocumentId)
            .distinct()
            .toList();
        Map<Long, KnowledgeDocument> documentsById = documents.findAllById(documentIds).stream()
            .collect(Collectors.toMap(KnowledgeDocument::getId, Function.identity()));
        record Scope(Long department, String name) {}
        Map<Scope, KnowledgeDocument> currentApprovedBySource = new HashMap<>();
        for (KnowledgeDocument document : documentsById.values()) {
            if (document.getStatus() != KnowledgeStatus.APPROVED) {
                continue;
            }
            currentApprovedBySource.merge(new Scope(document.getDepartmentId(), document.getSourceName()), document, (existing, candidate) ->
                candidate.getVersion() > existing.getVersion()
                    || (candidate.getVersion() == existing.getVersion()
                    && candidate.getId() > existing.getId()) ? candidate : existing);
        }

        List<TextSegment> segments = new ArrayList<>();
        for (String chunkId : chunkIds) {
            KnowledgeChunk chunk = chunksById.get(chunkId);
            if (chunk == null) {
                continue;
            }
            KnowledgeDocument document = documentsById.get(chunk.getDocumentId());
            if (document == null || document.getStatus() != KnowledgeStatus.APPROVED
                || !document.getId().equals(currentApprovedBySource.get(new Scope(document.getDepartmentId(), document.getSourceName())).getId())) {
                continue;
            }
            Map<String, String> metadata = new java.util.HashMap<>();
            metadata.put("chunkId", chunkId);
            metadata.put("documentId", Long.toString(chunk.getDocumentId()));
            metadata.put("version", Integer.toString(document.getVersion()));
            metadata.put("title", document.getTitle());
            metadata.put("approvalStatus", KnowledgeStatus.APPROVED.name());
            if (document.getDepartmentId() != null) {
                metadata.put("departmentId", Long.toString(document.getDepartmentId()));
            }
            segments.add(TextSegment.from(chunk.getContent(), Metadata.from(metadata)));
        }
        return List.copyOf(segments);
    }

    private static Integer tokenUsage(Response<Embedding> response) {
        TokenUsage usage = response == null ? null : response.tokenUsage();
        return usage == null ? null : usage.totalTokenCount();
    }

    private static long elapsedMs(long startedAt) {
        return (System.nanoTime() - startedAt) / 1_000_000;
    }

    @Override
    public List<Content> retrieve(Query query) {
        return retrieve(query.text(), null).stream().map(Content::from).toList();
    }
}
