package com.healbo.booking;

import com.healbo.ai.TraceUtils;
import com.healbo.common.ApiErrorWriter;
import com.healbo.identity.CurrentUser;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
public class AuditService {
    private static final Logger logger = LoggerFactory.getLogger(AuditService.class);
    private static final int MAX_FIELD_LENGTH = 128;

    private final AuditLogRepository repository;
    private final TransactionTemplate isolatedTransaction;

    public AuditService(AuditLogRepository repository, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.isolatedTransaction = new TransactionTemplate(transactionManager);
        this.isolatedTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void success(
            String actorId,
            String action,
            String targetType,
            String targetId,
            AuditDetails details
    ) {
        record(actorId, action, targetType, targetId, true, details);
    }

    public void successWithTrace(
            String traceId,
            String actorId,
            String action,
            String targetType,
            String targetId,
            AuditDetails details
    ) {
        repository.save(audit(traceId, actorId, action, targetType, targetId, true, details));
    }

    public void failureWithTrace(
            String traceId,
            String actorId,
            String action,
            String targetType,
            String targetId,
            AuditDetails details
    ) {
        repository.save(audit(traceId, actorId, action, targetType, targetId, false, details));
    }

    public void currentSuccess(String action, String targetType, String targetId, AuditDetails details) {
        success(currentActorId(), action, targetType, targetId, details);
    }

    public void currentFailure(String action, String targetType, String targetId, AuditDetails details) {
        failureAfterRollback(currentActorId(), action, targetType, targetId, details);
    }

    public void failure(
            String actorId,
            String action,
            String targetType,
            String targetId,
            AuditDetails details
    ) {
        record(actorId, action, targetType, targetId, false, details);
    }

    /**
     * Domain failures must roll back. Schedule the audit write for an isolated
     * transaction after that rollback so the failure record itself cannot keep
     * partial booking or cancellation writes alive.
     */
    public void failureAfterRollback(
            String actorId,
            String action,
            String targetType,
            String targetId,
            AuditDetails details
    ) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            try {
                failureWithTrace(traceId(), actorId, action, targetType, targetId, details);
            } catch (RuntimeException exception) {
                logger.warn("event=audit_failure_record_failed action={}", safe(action, "UNKNOWN"));
            }
            return;
        }
        scheduleFailureAfterRollback(traceId(), actorId, action, targetType, targetId, details);
    }

    public void failureAfterRollbackWithTrace(
            String traceId,
            String actorId,
            String action,
            String targetType,
            String targetId,
            AuditDetails details
    ) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            try {
                failureWithTrace(traceId, actorId, action, targetType, targetId, details);
            } catch (RuntimeException exception) {
                logger.warn("event=audit_failure_record_failed action={}", safe(action, "UNKNOWN"));
            }
            return;
        }
        scheduleFailureAfterRollback(traceId, actorId, action, targetType, targetId, details);
    }

    private void scheduleFailureAfterRollback(
            String traceId,
            String actorId,
            String action,
            String targetType,
            String targetId,
            AuditDetails details
    ) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != TransactionSynchronization.STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    isolatedTransaction.executeWithoutResult(transactionStatus -> repository.save(
                        audit(traceId, actorId, action, targetType, targetId, false, details)));
                } catch (RuntimeException exception) {
                    logger.warn("event=audit_failure_record_failed action={}",
                        safe(action, "UNKNOWN"));
                }
            }
        });
    }

    private void record(
            String actorId,
            String action,
            String targetType,
            String targetId,
            boolean success,
            AuditDetails details
    ) {
        repository.save(audit(actorId, action, targetType, targetId, success, details));
    }

    private AuditLog audit(
            String actorId,
            String action,
            String targetType,
            String targetId,
            boolean success,
            AuditDetails details
    ) {
        return audit(traceId(), actorId, action, targetType, targetId, success, details);
    }

    private AuditLog audit(
            String traceId,
            String actorId,
            String action,
            String targetType,
            String targetId,
            boolean success,
            AuditDetails details
    ) {
        AuditDetails safeDetails = details == null ? AuditDetails.empty() : details;
        String safeTraceId = safe(traceId, UUID.randomUUID().toString());
        if (safeTraceId.length() > 100) {
            safeTraceId = safeTraceId.substring(0, 100);
        }
        return success
            ? AuditLog.success(safeTraceId, safe(actorId, "system"), safe(action, "UNKNOWN"),
                safe(targetType, "UNKNOWN"), safe(targetId, "unknown"), safeDetails)
            : AuditLog.failure(safeTraceId, safe(actorId, "system"), safe(action, "UNKNOWN"),
                safe(targetType, "UNKNOWN"), safe(targetId, "unknown"), safeDetails);
    }

    private static String currentActorId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
            return user.id();
        }
        return "system";
    }

    private static String traceId() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            String requestTraceId = servletAttributes.getRequest().getHeader(ApiErrorWriter.TRACE_HEADER);
            if (requestTraceId != null && !requestTraceId.isBlank()) {
                return requestTraceId;
            }
        }
        String traceId = TraceUtils.currentTraceId();
        return traceId == null || traceId.isBlank() ? UUID.randomUUID().toString() : traceId;
    }

    private static String safe(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String normalized = value.trim().replaceAll("[^A-Za-z0-9._:-]", "_");
        if (normalized.isBlank()) {
            return fallback;
        }
        return normalized.length() <= MAX_FIELD_LENGTH
            ? normalized : normalized.substring(0, MAX_FIELD_LENGTH);
    }
}
