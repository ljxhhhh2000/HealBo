package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healbo.ai.TriageResult;
import com.healbo.conversation.TriageSessionDocument;
import com.healbo.conversation.TriageSessionRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class BookingSafetyServiceTest {
    private final TriageSessionRepository triageSessions = mock(TriageSessionRepository.class);
    private final EmergencyHoldService holds = mock(EmergencyHoldService.class);
    private final BookingSafetyService service = new BookingSafetyService(holds, triageSessions);

    @Test
    void allowsBookingWhenPatientHasNoTriageSession() {
        when(triageSessions.findByPatientIdOrderByCreatedAtDesc("patient-1")).thenReturn(List.of());

        assertThat(service.isEmergencyBlocked("patient-1")).isFalse();
        verify(triageSessions).findByPatientIdOrderByCreatedAtDesc("patient-1");
    }

    @Test
    void blocksBookingWhenLatestTriageRequiresEmergencyCare() {
        when(triageSessions.findByPatientIdOrderByCreatedAtDesc("patient-1"))
            .thenReturn(List.of(session("latest", true), session("older", false)));

        assertThat(service.isEmergencyBlocked("patient-1")).isTrue();
    }

    @Test
    void allowsBookingWhenLatestTriageDoesNotRequireEmergencyCare() {
        when(triageSessions.findByPatientIdOrderByCreatedAtDesc("patient-1"))
            .thenReturn(List.of(session("latest", false), session("older", true)));

        assertThat(service.isEmergencyBlocked("patient-1")).isFalse();
    }

    @Test
    void allowsBookingWhenLatestSessionHasNoResult() {
        when(triageSessions.findByPatientIdOrderByCreatedAtDesc("patient-1"))
            .thenReturn(List.of(new TriageSessionDocument(
                "patient-1", "conversation-1", "summary", null, "rules", "model")));

        assertThat(service.isEmergencyBlocked("patient-1")).isFalse();
    }

    @Test
    void activeDurableHoldBlocksEvenWhenLatestMongoTriageIsSafe() {
        when(holds.isBlocked("patient-1")).thenReturn(true);
        when(triageSessions.findByPatientIdOrderByCreatedAtDesc("patient-1"))
            .thenReturn(List.of(session("latest", false)));

        assertThat(service.isEmergencyBlocked("patient-1")).isTrue();
    }

    @Test
    void mongoTriageLookupFailureFailsClosed() {
        when(triageSessions.findByPatientIdOrderByCreatedAtDesc("patient-1"))
            .thenThrow(new IllegalStateException("Mongo unavailable"));

        assertThat(service.isEmergencyBlocked("patient-1")).isTrue();
    }

    private static TriageSessionDocument session(String id, boolean emergency) {
        TriageSessionDocument session = new TriageSessionDocument(
            "patient-1", "conversation-" + id, "synthetic summary",
            new TriageResult(List.of(1L), "EMERGENCY", List.of(), List.of(), 1.0, emergency),
            "rules", "model");
        org.springframework.test.util.ReflectionTestUtils.setField(session, "createdAt",
            Instant.parse(id.equals("latest") ? "2026-11-24T10:00:00Z" : "2026-11-23T10:00:00Z"));
        return session;
    }
}
