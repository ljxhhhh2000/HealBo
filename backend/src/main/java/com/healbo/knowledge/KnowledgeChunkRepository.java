package com.healbo.knowledge;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KnowledgeChunkRepository extends JpaRepository<KnowledgeChunk, Long> {
    List<KnowledgeChunk> findByDocumentIdOrderByChunkIndexAsc(Long documentId);

    List<KnowledgeChunk> findByMilvusIdIn(Collection<String> milvusIds);

    void deleteByDocumentId(Long documentId);
}
