package com.healbo.knowledge;

import java.time.Instant;

public record KnowledgeSummary(
    Long id, String title, String sourceName, int version, KnowledgeStatus status,
    Long departmentId, String uploadedBy, Instant createdAt, Instant approvedAt
) {}
