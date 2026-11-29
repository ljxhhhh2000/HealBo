package com.healbo.conversation;

import java.time.Instant;
import java.util.Map;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("messages")
public class MessageDocument {
    public enum Role { USER, ASSISTANT, SYSTEM }

    @Id
    private String id;
    @Indexed
    private String conversationId;
    private Role role;
    private String content;
    private Map<String, Object> metadata;
    private Instant createdAt;

    protected MessageDocument() {}

    private MessageDocument(String conversationId, Role role, String content) {
        this.conversationId = conversationId;
        this.role = role;
        this.content = content;
        this.metadata = Map.of();
        this.createdAt = Instant.now();
    }

    public static MessageDocument user(String conversationId, String content) {
        return new MessageDocument(conversationId, Role.USER, content);
    }

    public static MessageDocument assistant(String conversationId, String content) {
        return new MessageDocument(conversationId, Role.ASSISTANT, content);
    }

    public static MessageDocument system(String conversationId, String content) {
        return new MessageDocument(conversationId, Role.SYSTEM, content);
    }

    public String getId() { return id; }
    public String getConversationId() { return conversationId; }
    public Role getRole() { return role; }
    public String getContent() { return content; }
    public Map<String, Object> getMetadata() { return metadata; }
    public Instant getCreatedAt() { return createdAt; }

    void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    void preservePersistenceIdentity(String id, Instant createdAt, Map<String, Object> metadata) {
        this.id = id;
        this.createdAt = createdAt;
        setMetadata(metadata);
    }

    public void setMetadata(Map<String, Object> metadata) {
        this.metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
