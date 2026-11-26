package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healbo.identity.CurrentUser;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class AuditServiceTest {
    private final AuditLogRepository repository = mock(AuditLogRepository.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final AuditService service = new AuditService(repository, transactions);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recordsCurrentInternalActorAndAllowlistedModelVersionsWithoutDirectIdentifiers() {
        CurrentUser user = new CurrentUser("internal-admin-id", "private-username", "ignored", Set.of("ADMIN"));
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));

        service.currentSuccess("KNOWLEDGE_APPROVE", "KNOWLEDGE", "42", new AuditDetails(
            "model\nraw prompt", "healbo-embedding-v1", "2", "rules-v1", "safety-v1",
            "knowledge_approve", "INDEXED", 3, 12L, 7, 30L));

        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository).save(saved.capture());
        AuditLog audit = saved.getValue();
        assertThat(audit.getActorId()).isEqualTo("internal-admin-id");
        assertThat(audit.getAction()).isEqualTo("KNOWLEDGE_APPROVE");
        assertThat(audit.getTargetType()).isEqualTo("KNOWLEDGE");
        assertThat(audit.getTargetId()).isEqualTo("42");
        assertThat(audit.getResult()).isEqualTo("SUCCESS");
        assertThat(audit.getTraceId()).isNotBlank();
        assertThat(audit.getDetailJson())
            .contains("healbo-embedding-v1", "knowledgeVersion", "safety-v1", "scheduleId")
            .doesNotContain("private-username", "raw prompt", "password", "apiKey", "symptom");
    }

    @Test
    void failureOutsideTransactionIsRecordedWithoutRawExceptionDetails() {
        service.currentFailure("APPOINTMENT_CREATE", "APPOINTMENT", "pending",
            new AuditDetails(null, null, null, null, null, null,
                "raw symptoms 13900000000 password=secret", null, null, null, null));

        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getResult()).isEqualTo("FAILURE");
        assertThat(saved.getValue().getDetailJson())
            .contains("REDACTED")
            .doesNotContain("13900000000", "password=secret", "raw symptoms");
    }
    @Test
    void explicitTraceIdIsSanitizedAndPreservedForBookingAudit() {
        service.successWithTrace("trace-1\nuntrusted", "p1", "APPOINTMENT_CREATE",
            "APPOINTMENT", "42", AuditDetails.empty());

        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getTraceId()).isEqualTo("trace-1_untrusted");
    }

    @Test
    void failureAuditUsesIsolatedTransactionOnlyAfterDomainRollback() {
        when(transactions.getTransaction(any(TransactionDefinition.class)))
            .thenReturn(mock(TransactionStatus.class));
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.failureAfterRollback("p1", "APPOINTMENT_CREATE", "APPOINTMENT", "pending",
                AuditDetails.empty());
            verifyNoInteractions(repository);

            TransactionSynchronization synchronization = TransactionSynchronizationManager
                .getSynchronizations().getFirst();
            synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

            ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
            verify(repository).save(saved.capture());
            assertThat(saved.getValue().getResult()).isEqualTo("FAILURE");
            assertThat(saved.getValue().getAction()).isEqualTo("APPOINTMENT_CREATE");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

}
