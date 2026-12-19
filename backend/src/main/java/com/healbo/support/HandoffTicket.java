package com.healbo.support;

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
@Table(name = "handoff_ticket")
public class HandoffTicket {
    public enum Status { OPEN, RESOLVED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "patient_id", nullable = false, length = 100)
    private String patientId;

    @Column(name = "conversation_id", length = 100)
    private String conversationId;

    @Column(nullable = false, length = 100)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    public enum Resolution { ANSWERED, REFERRED, FOLLOW_UP_ARRANGED, DUPLICATE }

    @Column(name = "resolved_by", length = 100)
    private String resolvedBy;

    @Enumerated(EnumType.STRING)
    @Column(length = 40)
    private Resolution resolution;

    public String getResolvedBy() { return resolvedBy; }
    public Resolution getResolution() { return resolution; }

    protected HandoffTicket() {}

    public HandoffTicket(String patientId, String conversationId, String reason) {
        this.patientId = patientId;
        this.conversationId = conversationId;
        this.reason = reason;
        this.status = Status.OPEN;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getPatientId() { return patientId; }
    public String getConversationId() { return conversationId; }
    public String getReason() { return reason; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getResolvedAt() { return resolvedAt; }

    public void resolve(String actor, Resolution outcome) {
        if (status == Status.OPEN) {
            resolvedBy = actor;
            resolution = outcome;
            status = Status.RESOLVED;
            resolvedAt = Instant.now();
        }
    }
}
