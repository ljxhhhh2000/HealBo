package com.healbo.booking;

import java.time.Instant;

public record AuditLogView(
    Long id,
    String traceId,
    String actorId,
    String action,
    String targetType,
    String targetId,
    String result,
    Instant createdAt
) {
    public static AuditLogView from(AuditLog auditLog) {
        return new AuditLogView(
            auditLog.getId(),
            auditLog.getTraceId(),
            auditLog.getActorId(),
            auditLog.getAction(),
            auditLog.getTargetType(),
            auditLog.getTargetId(),
            auditLog.getResult(),
            auditLog.getCreatedAt()
        );
    }
}
