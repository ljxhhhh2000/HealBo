package com.healbo.knowledge;

import com.healbo.ai.AiProperties;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.TraceUtils;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.output.TokenUsage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KnowledgeIndexService {
    private static final Logger logger = LoggerFactory.getLogger(KnowledgeIndexService.class);
    private static final String PROMPT_VERSION = "healbo-embedding-v1";

    private final KnowledgeDocumentRepository documents;
    private final KnowledgeChunkRepository chunks;
    private final EmbeddingModel model;
    private final MilvusKnowledgeStore store;
    private final KnowledgeChunker chunker;
    private final TransactionTemplate transactions;
    private final ModelCallLogger modelLogger;
    private final AiProperties properties;

    public KnowledgeIndexService(
        KnowledgeDocumentRepository documents,
        KnowledgeChunkRepository chunks,
        EmbeddingModel model,
        @Lazy MilvusKnowledgeStore store,
        PlatformTransactionManager transactionManager,
        ModelCallLogger modelLogger,
        AiProperties properties
    ) {
        this.documents = documents;
        this.chunks = chunks;
        this.model = model;
        this.store = store;
        this.chunker = new KnowledgeChunker();
        this.transactions = new TransactionTemplate(transactionManager);
        this.modelLogger = modelLogger;
        this.properties = properties;
    }

    public KnowledgeView approveAndIndex(Long documentId) {
        List<String> newVectorIds = new ArrayList<>();
        AtomicReference<KnowledgeDocument> documentReference = new AtomicReference<>();
        try {
            return transactions.execute(status -> {
                KnowledgeDocument document = documents.findByIdForUpdate(documentId)
                    .orElseThrow(() -> notFound("Knowledge document not found"));
                if (document.getStatus() != KnowledgeStatus.DRAFT) {
                    throw notFound("Knowledge document not found");
                }
                documentReference.set(document);

                deleteStoredVectors(documentId);
                chunks.deleteByDocumentId(documentId);

                for (KnowledgeChunker.KnowledgePiece piece : chunker.chunk(document.getContent())) {
                    String chunkId = documentId + ":" + document.getVersion() + ":" + piece.index();
                    chunks.save(new KnowledgeChunk(documentId, piece.index(), piece.content(), chunkId));

                    Map<String, String> metadata = new HashMap<>();
                    metadata.put("chunkId", chunkId);
                    metadata.put("documentId", documentId.toString());
                    metadata.put("version", Integer.toString(document.getVersion()));
                    metadata.put("approvalStatus", KnowledgeStatus.APPROVED.name());
                    metadata.put("title", document.getTitle());
                    if (document.getDepartmentId() != null) {
                        metadata.put("departmentId", Long.toString(document.getDepartmentId()));
                    }
                    float[] vector = embed(
                        TextSegment.from(piece.content(), Metadata.from(metadata)),
                        document.getUploadedBy());
                    newVectorIds.add(chunkId);
                    store.upsert(chunkId, vector, metadata);
                }

                document.approve(Instant.now());
                documents.save(document);
                return KnowledgeView.from(document);
            });
        } catch (RuntimeException exception) {
            KnowledgeDocument document = documentReference.get();
            if (document != null) {
                document.restoreDraft();
            }
            cleanupVectors(newVectorIds, documentId);
            if (exception instanceof ResponseStatusException statusException
                    && statusException.getStatusCode() == HttpStatus.NOT_FOUND) {
                throw statusException;
            }
            throw unavailable("Knowledge indexing is temporarily unavailable", exception);
        }
    }

    public KnowledgeView archive(Long documentId) {
        try {
            return transactions.execute(status -> {
                KnowledgeDocument document = documents.findByIdForUpdate(documentId)
                    .orElseThrow(() -> notFound("Knowledge document not found"));
                deleteStoredVectors(documentId);
                document.archive();
                documents.save(document);
                return KnowledgeView.from(document);
            });
        } catch (RuntimeException exception) {
            if (exception instanceof ResponseStatusException statusException
                    && statusException.getStatusCode() == HttpStatus.NOT_FOUND) {
                throw statusException;
            }
            throw unavailable("Knowledge archiving is temporarily unavailable", exception);
        }
    }

    private float[] embed(TextSegment segment, String userId) {
        String traceId = TraceUtils.currentTraceId();
        long startedAt = System.nanoTime();
        try {
            Response<Embedding> response = model.embed(segment);
            float[] vector = response.content().vector();
            modelLogger.log(userId, traceId, "EMBED", properties.embeddingModel(), PROMPT_VERSION,
                elapsedMs(startedAt), true, 0, tokenUsage(response));
            return vector;
        } catch (RuntimeException exception) {
            modelLogger.log(userId, traceId, "EMBED", properties.embeddingModel(), PROMPT_VERSION,
                elapsedMs(startedAt), false, 0, null);
            throw exception;
        }
    }

    private static Integer tokenUsage(Response<Embedding> response) {
        TokenUsage usage = response == null ? null : response.tokenUsage();
        return usage == null ? null : usage.totalTokenCount();
    }

    private static long elapsedMs(long startedAt) {
        return (System.nanoTime() - startedAt) / 1_000_000;
    }

    private void deleteStoredVectors(Long documentId) {
        List<String> vectorIds = chunks.findByDocumentIdOrderByChunkIndexAsc(documentId).stream()
            .map(KnowledgeChunk::getMilvusId)
            .filter(id -> id != null && !id.isBlank())
            .toList();
        if (!vectorIds.isEmpty()) {
            store.delete(vectorIds);
        }
    }

    private void cleanupVectors(List<String> vectorIds, Long documentId) {
        if (vectorIds.isEmpty()) {
            return;
        }
        try {
            store.delete(vectorIds);
        } catch (RuntimeException exception) {
            logger.warn("event=vector_cleanup_failed traceId={} documentId={}",
                TraceUtils.currentTraceId(), documentId);
        }
    }

    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private ResponseStatusException unavailable(String message, RuntimeException cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message, cause);
    }
}
