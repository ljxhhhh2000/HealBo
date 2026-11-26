package com.healbo.booking;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "audit_log")
public class AuditLog {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trace_id", nullable = false, length = 100)
    private String traceId;

    @Column(name = "actor_id", nullable = false, length = 100)
    private String actorId;

    @Column(nullable = false, length = 100)
    private String action;

    @Column(name = "target_type", nullable = false, length = 50)
    private String targetType;

    @Column(name = "target_id", nullable = false, length = 100)
    private String targetId;

    @Column(nullable = false, length = 20)
    private String result;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "detail_json", columnDefinition = "JSON")
    private String detailJson;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditLog() {}

    private AuditLog(
            String traceId,
            String actorId,
            String action,
            String targetType,
            String targetId,
            String result,
            Object detail
    ) {
        this.traceId = requireText(traceId, "traceId");
        this.actorId = requireText(actorId, "actorId");
        this.action = requireText(action, "action");
        this.targetType = requireText(targetType, "targetType");
        this.targetId = requireText(targetId, "targetId");
        this.result = requireText(result, "result");
        this.detailJson = detail == null ? null : writeJson(detail);
    }

    public static AuditLog success(
            String traceId,
            String actorId,
            String action,
            String targetType,
            String targetId,
            Object detail
    ) {
        return new AuditLog(
            traceId, actorId, action, targetType, targetId, "SUCCESS", detail);
    }

    public static AuditLog failure(
            String traceId,
            String actorId,
            String action,
            String targetType,
            String targetId,
            Object detail
    ) {
        return new AuditLog(
            traceId, actorId, action, targetType, targetId, "FAILURE", detail);
    }

    public Long getId() { return id; }
    public String getTraceId() { return traceId; }
    public String getActorId() { return actorId; }
    public String getAction() { return action; }
    public String getTargetType() { return targetType; }
    public String getTargetId() { return targetId; }
    public String getResult() { return result; }
    public String getDetailJson() { return detailJson; }
    public Instant getCreatedAt() { return createdAt; }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }

    private static String writeJson(Object detail) {
        try {
            return MAPPER.writeValueAsString(detail);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Audit detail must be JSON serializable", exception);
        }
    }
}
