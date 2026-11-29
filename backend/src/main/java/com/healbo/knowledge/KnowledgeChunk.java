package com.healbo.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "knowledge_chunk")
public class KnowledgeChunk {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "document_id", nullable = false)
    private Long documentId;

    @Column(name = "chunk_index", nullable = false)
    private int chunkIndex;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "milvus_id", length = 100)
    private String milvusId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected KnowledgeChunk() {}

    public KnowledgeChunk(Long documentId, int chunkIndex, String content, String milvusId) {
        this.documentId = documentId;
        this.chunkIndex = chunkIndex;
        this.content = content;
        this.milvusId = milvusId;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getDocumentId() { return documentId; }
    public int getChunkIndex() { return chunkIndex; }
    public String getContent() { return content; }
    public String getMilvusId() { return milvusId; }
    public Instant getCreatedAt() { return createdAt; }
}
