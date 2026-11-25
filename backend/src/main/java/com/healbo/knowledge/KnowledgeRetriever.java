package com.healbo.knowledge;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

@Service
public class KnowledgeRetriever implements ContentRetriever {
    private static final int TOP_K = 5;

    private final EmbeddingModel model;
    private final MilvusKnowledgeStore store;
    private final KnowledgeChunkRepository chunks;
    private final KnowledgeDocumentRepository documents;

    public KnowledgeRetriever(
            EmbeddingModel model,
            @Lazy MilvusKnowledgeStore store,
            KnowledgeChunkRepository chunks,
            KnowledgeDocumentRepository documents
    ) {
        this.model = model;
        this.store = store;
        this.chunks = chunks;
        this.documents = documents;
    }

    public List<TextSegment> retrieve(String question) {
        return retrieve(question, null);
    }

    public List<TextSegment> retrieve(String question, Long departmentId) {
        Objects.requireNonNull(question, "question");
        float[] vector = model.embed(question).content().vector();
        List<MilvusKnowledgeStore.VectorMatch> matches = store.search(vector, TOP_K, departmentId);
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

        List<TextSegment> segments = new ArrayList<>();
        for (String chunkId : chunkIds) {
            KnowledgeChunk chunk = chunksById.get(chunkId);
            if (chunk == null) {
                continue;
            }
            KnowledgeDocument document = documentsById.get(chunk.getDocumentId());
            if (document == null || document.getStatus() != KnowledgeStatus.APPROVED) {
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

    @Override
    public List<Content> retrieve(Query query) {
        return retrieve(query.text(), null).stream().map(Content::from).toList();
    }
}
