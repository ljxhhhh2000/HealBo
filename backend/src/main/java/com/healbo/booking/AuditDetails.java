package com.healbo.booking;

import java.util.regex.Pattern;

/**
 * Allowlisted audit metadata. Never add prompts, symptoms, credentials, response
 * text, usernames, or arbitrary request objects to this record.
 */
public record AuditDetails(
    String modelName,
    String promptVersion,
    String knowledgeVersion,
    String ruleVersion,
    String policyVersion,
    String toolName,
    String reasonCode,
    Integer sourceCount,
    Long latencyMs,
    Integer tokenUsage,
    Long scheduleId
) {
    private static final Pattern REASON_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    private static final Pattern MODEL_NAME = Pattern.compile("[A-Za-z0-9._:/-]{1,128}");
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z0-9_:-]{1,128}");
    private static final Pattern KNOWLEDGE_VERSION = Pattern.compile("[0-9]{1,10}");

    public AuditDetails {
        modelName = modelName != null && MODEL_NAME.matcher(modelName).matches() ? modelName : null;
        promptVersion = promptVersion != null && VERSION.matcher(promptVersion).matches() ? promptVersion : null;
        knowledgeVersion = knowledgeVersion != null && KNOWLEDGE_VERSION.matcher(knowledgeVersion).matches()
            ? knowledgeVersion : null;
        ruleVersion = ruleVersion != null && VERSION.matcher(ruleVersion).matches() ? ruleVersion : null;
        policyVersion = policyVersion != null && VERSION.matcher(policyVersion).matches() ? policyVersion : null;
        toolName = toolName != null && TOOL_NAME.matcher(toolName).matches() ? toolName : null;
        reasonCode = reasonCode == null ? null
            : REASON_CODE.matcher(reasonCode).matches() ? reasonCode : "REDACTED";
        sourceCount = sourceCount == null || sourceCount < 0 ? null : sourceCount;
        latencyMs = latencyMs == null || latencyMs < 0 ? null : latencyMs;
        tokenUsage = tokenUsage == null || tokenUsage < 0 ? null : tokenUsage;
    }

    public static AuditDetails failure(RuntimeException error) {
        return reason(error instanceof org.springframework.web.server.ResponseStatusException status
                && status.getStatusCode().is4xxClientError()
            ? "HTTP_" + status.getStatusCode().value()
            : error.getClass().getSimpleName().toUpperCase(java.util.Locale.ROOT));
    }

    public static AuditDetails reason(String reason) { return schedule(reason, null); }

    public static AuditDetails schedule(String reason, Long scheduleId) {
        return new AuditDetails(null, null, null, null, null, null, reason, null, null, null, scheduleId);
    }

    public static AuditDetails empty() {
        return new AuditDetails(null, null, null, null, null, null, null, null, null, null, null);
    }
}
