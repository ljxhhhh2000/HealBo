package com.healbo.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "idempotency_record")
public class IdempotencyRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, length = 100)
    private String userId;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, columnDefinition = "CHAR(64)")
    private String requestHash;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "appointment_id")
    private Long appointmentId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_json", columnDefinition = "JSON")
    private String responseJson;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected IdempotencyRecord() {}

    public IdempotencyRecord(String userId, String idempotencyKey, String requestHash) {
        validateClaim(userId, idempotencyKey, requestHash);
        this.userId = userId;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.status = "PROCESSING";
    }

    static void validateClaim(String userId, String idempotencyKey, String requestHash) {
        requireText(userId, "userId");
        requireText(idempotencyKey, "idempotencyKey");
        requireHash(requestHash);
    }

    public Long getId() { return id; }
    public String getUserId() { return userId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public String getStatus() { return status; }
    public Long getAppointmentId() { return appointmentId; }
    public String getResponseJson() { return responseJson; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void complete(Long appointmentId, String responseJson) {
        if (!"PROCESSING".equals(status)) {
            throw new IllegalStateException("Only a processing idempotency record can complete");
        }
        this.appointmentId = Objects.requireNonNull(appointmentId, "appointmentId");
        this.responseJson = Objects.requireNonNull(responseJson, "responseJson");
        this.status = "COMPLETED";
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        if (value.length() > 100) {
            throw new IllegalArgumentException(field + " must be at most 100 characters");
        }
        return value;
    }

    private static String requireHash(String value) {
        if (value == null || !value.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalArgumentException("requestHash must be a SHA-256 hex digest");
        }
        return value;
    }
}
