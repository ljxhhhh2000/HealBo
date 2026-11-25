package com.healbo.knowledge;

import java.time.Instant;

public record KnowledgeView(
        Long id,
        String title,
        String sourceName,
        String content,
        int version,
        KnowledgeStatus status,
        Long departmentId,
        String uploadedBy,
        Instant createdAt,
        Instant approvedAt
) {
    public static KnowledgeView from(KnowledgeDocument document) {
        return new KnowledgeView(
            document.getId(),
            document.getTitle(),
            document.getSourceName(),
            document.getContent(),
            document.getVersion(),
            document.getStatus(),
            document.getDepartmentId(),
            document.getUploadedBy(),
            document.getCreatedAt(),
            document.getApprovedAt()
        );
    }
}
