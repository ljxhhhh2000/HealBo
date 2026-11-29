package com.healbo.ai;

import com.healbo.booking.AuditDetails;
import com.healbo.booking.AuditService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class ModelCallLogger {
    private static final Logger logger = LoggerFactory.getLogger(ModelCallLogger.class);
    private static final String UNKNOWN = "unknown";
    private final Map<String, AtomicLong> operationCounts = new ConcurrentHashMap<>();
    private final AuditService audit;

    public ModelCallLogger() {
        this(null);
    }

    @Autowired
    public ModelCallLogger(AuditService audit) {
        this.audit = audit;
    }

    public void log(
            String userId,
            String traceId,
            String operation,
            long latencyMs,
            boolean success,
            int sourceCount
    ) {
        log(userId, traceId, operation, UNKNOWN, UNKNOWN, latencyMs, success, sourceCount, null);
    }

    public void log(
            String userId,
            String traceId,
            String operation,
            String modelName,
            String promptVersion,
            long latencyMs,
            boolean success,
            int sourceCount,
            Integer tokenUsage
    ) {
        operationCounts.computeIfAbsent(safeField(operation), ignored -> new AtomicLong()).incrementAndGet();
        logger.info("event=model_call traceId={} userIdHash={} operation={} modelName={} "
                + "promptVersion={} latencyMs={} sourceCount={} tokenUsage={} outcome={}",
            safeField(traceId), hashUserId(userId), safeField(operation), safeField(modelName),
            safeField(promptVersion), Math.max(0, latencyMs), Math.max(0, sourceCount),
            tokenUsage == null || tokenUsage < 0 ? UNKNOWN : tokenUsage,
            success ? "SUCCESS" : "FAILURE");
        if (audit != null) {
            try {
                AuditDetails details = new AuditDetails(modelName, promptVersion, null, null, null,
                    null, null, sourceCount, latencyMs, tokenUsage, null);
                if (success) {
                    audit.successWithTrace(traceId, userId, "MODEL_CALL", "MODEL", operation, details);
                } else {
                    audit.failureWithTrace(traceId, userId, "MODEL_CALL", "MODEL", operation, details);
                }
            } catch (RuntimeException exception) {
                logger.warn("event=model_call_audit_failed operation={}", safeField(operation));
            }
        }
    }

    public void logRequest(
            String userId,
            String traceId,
            String operation,
            long latencyMs,
            String outcome
    ) {
        String safeOutcome = switch (outcome == null ? "" : outcome) {
            case "SUCCESS", "FAILURE", "HANDOFF" -> outcome;
            default -> UNKNOWN;
        };
        logger.info("event=chat_request traceId={} userIdHash={} operation={} latencyMs={} outcome={}",
            safeField(traceId), hashUserId(userId), safeField(operation), Math.max(0, latencyMs), safeOutcome);
    }

    public Map<String, Long> operationCounts() {
        return operationCounts.entrySet().stream()
            .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().get(),
                (left, right) -> left, TreeMap::new));
    }

    public void resetOperationCounts() {
        operationCounts.clear();
    }

    private static String hashUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            return "anonymous";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(userId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String safeField(String value) {
        if (value == null || value.isBlank()) {
            return UNKNOWN;
        }
        String safe = value.replaceAll("[^A-Za-z0-9._:-]", "_");
        return safe.length() <= 128 ? safe : safe.substring(0, 128);
    }
}
