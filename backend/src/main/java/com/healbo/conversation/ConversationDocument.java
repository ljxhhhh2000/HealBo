package com.healbo.conversation;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("conversations")
public class ConversationDocument {
    @Id
    private String id;
    @Indexed
    private String patientId;
    private String title;
    private boolean removed;

    public boolean isRemoved() { return removed; }
    private Instant createdAt;
    private Instant updatedAt;

    protected ConversationDocument() {}

    public ConversationDocument(String patientId, String title) {
        this.patientId = patientId;
        this.title = title;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public String getId() { return id; }
    public String getPatientId() { return patientId; }
    public String getTitle() { return title; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void setPatientId(String patientId) { this.patientId = patientId; }
    public void setTitle(String title) {
        this.title = title;
        this.updatedAt = Instant.now();
    }
    public void touch() { this.updatedAt = Instant.now(); }
}
