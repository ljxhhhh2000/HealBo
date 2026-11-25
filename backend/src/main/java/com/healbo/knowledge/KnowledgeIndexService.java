package com.healbo.knowledge;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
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

    private final KnowledgeDocumentRepository documents;
    private final KnowledgeChunkRepository chunks;
    private final EmbeddingModel model;
    private final MilvusKnowledgeStore store;
    private final KnowledgeChunker chunker;
    private final TransactionTemplate transactions;

    public KnowledgeIndexService(
        KnowledgeDocumentRepository documents,
        KnowledgeChunkRepository chunks,
        EmbeddingModel model,
        @Lazy MilvusKnowledgeStore store,
        PlatformTransactionManager transactionManager
    ) {
        this.documents = documents;
        this.chunks = chunks;
        this.model = model;
        this.store = store;
        this.chunker = new KnowledgeChunker();
        this.transactions = new TransactionTemplate(transactionManager);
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
                    Response<Embedding> response = model.embed(
                        TextSegment.from(piece.content(), Metadata.from(metadata)));
                    float[] vector = response.content().vector();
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
            logger.warn("Failed to clean Milvus vectors for knowledge document {}", documentId, exception);
        }
    }

    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private ResponseStatusException unavailable(String message, RuntimeException cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message, cause);
    }
}
