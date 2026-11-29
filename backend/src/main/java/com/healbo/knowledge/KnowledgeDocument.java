package com.healbo.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "knowledge_document")
public class KnowledgeDocument {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "source_name", nullable = false, length = 255)
    private String sourceName;

    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String content;

    @Column(name = "department_id")
    private Long departmentId;

    @Column(nullable = false)
    private int version;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private KnowledgeStatus status;

    @Column(name = "uploaded_by", nullable = false, length = 100)
    private String uploadedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "approved_at")
    private Instant approvedAt;

    protected KnowledgeDocument() {}

    public KnowledgeDocument(
            String title, String sourceName, String content, String uploadedBy, int version
    ) {
        this(title, sourceName, content, uploadedBy, version, null);
    }

    public KnowledgeDocument(
            String title, String sourceName, String content, String uploadedBy, int version, Long departmentId
    ) {
        this.title = title;
        this.sourceName = sourceName;
        this.content = content;
        this.uploadedBy = uploadedBy;
        this.version = version;
        this.departmentId = departmentId;
        this.status = KnowledgeStatus.DRAFT;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public Long getDepartmentId() { return departmentId; }
    public String getSourceName() { return sourceName; }
    public String getContent() { return content; }
    public int getVersion() { return version; }
    public KnowledgeStatus getStatus() { return status; }
    public String getUploadedBy() { return uploadedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getApprovedAt() { return approvedAt; }

    public void approve(Instant approvedAt) {
        this.status = KnowledgeStatus.APPROVED;
        this.approvedAt = approvedAt;
    }

    public void restoreDraft() {
        this.status = KnowledgeStatus.DRAFT;
        this.approvedAt = null;
    }

    public void restoreApproved(Instant approvedAt) {
        this.status = KnowledgeStatus.APPROVED;
        this.approvedAt = approvedAt;
    }

    public void archive() {
        this.status = KnowledgeStatus.ARCHIVED;
    }
}
