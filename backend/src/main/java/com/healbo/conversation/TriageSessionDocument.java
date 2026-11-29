package com.healbo.conversation;

import com.healbo.ai.TriageResult;
import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("triage_sessions")
@CompoundIndex(name = "patient_created_at", def = "{'patientId': 1, 'createdAt': -1}")
public class TriageSessionDocument {
    @Id
    private String id;
    private String patientId;
    private String conversationId;
    private String sanitizedSummary;
    private TriageResult result;
    private String ruleVersion;
    private String modelName;
    private Instant createdAt;

    protected TriageSessionDocument() {}

    public TriageSessionDocument(
            String patientId,
            String conversationId,
            String sanitizedSummary,
            TriageResult result,
            String ruleVersion,
            String modelName
    ) {
        this.patientId = patientId;
        this.conversationId = conversationId;
        this.sanitizedSummary = sanitizedSummary;
        this.result = result;
        this.ruleVersion = ruleVersion;
        this.modelName = modelName;
        this.createdAt = Instant.now();
    }

    public String getId() { return id; }
    public String getPatientId() { return patientId; }
    public String getConversationId() { return conversationId; }
    public String getSanitizedSummary() { return sanitizedSummary; }
    public TriageResult getResult() { return result; }
    public String getRuleVersion() { return ruleVersion; }
    public String getModelName() { return modelName; }
    public Instant getCreatedAt() { return createdAt; }
}
