package com.healbo.knowledge;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class KnowledgeIndexService {
    private static final Logger logger = LoggerFactory.getLogger(KnowledgeIndexService.class);

    private final KnowledgeDocumentRepository documents;
    private final KnowledgeChunkRepository chunks;
    private final EmbeddingModel model;
    private final MilvusKnowledgeStore store;
    private final KnowledgeChunker chunker;

    public KnowledgeIndexService(
        KnowledgeDocumentRepository documents,
        KnowledgeChunkRepository chunks,
        EmbeddingModel model,
        @Lazy MilvusKnowledgeStore store
    ) {
        this.documents = documents;
        this.chunks = chunks;
        this.model = model;
        this.store = store;
        this.chunker = new KnowledgeChunker();
    }

    public KnowledgeView approveAndIndex(Long documentId) {
        KnowledgeDocument document = documents.findById(documentId)
            .orElseThrow(() -> notFound("Knowledge document not found"));
        if (document.getStatus() != KnowledgeStatus.DRAFT) {
            throw notFound("Knowledge document not found");
        }

        List<String> newVectorIds = new ArrayList<>();
        try {
            deleteStoredVectors(documentId);
            chunks.deleteByDocumentId(documentId);

            for (KnowledgeChunker.KnowledgePiece piece : chunker.chunk(document.getContent())) {
                String chunkId = documentId + ":" + document.getVersion() + ":" + piece.index();
                chunks.save(new KnowledgeChunk(documentId, piece.index(), piece.content(), chunkId));

                Map<String, String> metadata = Map.of(
                    "chunkId", chunkId,
                    "documentId", documentId.toString(),
                    "version", Integer.toString(document.getVersion()),
                    "approvalStatus", KnowledgeStatus.APPROVED.name(),
                    "title", document.getTitle()
                );
                Response<Embedding> response = model.embed(
                    TextSegment.from(piece.content(), Metadata.from(metadata)));
                float[] vector = response.content().vector();
                newVectorIds.add(chunkId);
                store.upsert(chunkId, vector, metadata);
            }

            document.approve(Instant.now());
            documents.save(document);
            return KnowledgeView.from(document);
        } catch (RuntimeException exception) {
            document.restoreDraft();
            cleanupVectors(newVectorIds, documentId);
            throw unavailable("Knowledge indexing is temporarily unavailable", exception);
        }
    }

    public KnowledgeView archive(Long documentId) {
        KnowledgeDocument document = documents.findById(documentId)
            .orElseThrow(() -> notFound("Knowledge document not found"));
        deleteStoredVectors(documentId);
        document.archive();
        documents.save(document);
        return KnowledgeView.from(document);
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
