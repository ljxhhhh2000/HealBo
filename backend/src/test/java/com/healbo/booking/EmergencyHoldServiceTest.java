package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class EmergencyHoldServiceTest {
    private final EmergencyHoldRepository repository = mock(EmergencyHoldRepository.class);
    private final EmergencyHoldService service = new EmergencyHoldService(repository);

    @Test
    void recordsDurableActiveHoldWithSafeReasonAndTimestamps() {
        when(repository.save(any(EmergencyHold.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.recordEmergency("patient-1", "DETERMINISTIC_RULE");

        ArgumentCaptor<EmergencyHold> captor = ArgumentCaptor.forClass(EmergencyHold.class);
        verify(repository).save(captor.capture());
        EmergencyHold hold = captor.getValue();
        assertThat(hold.getPatientId()).isEqualTo("patient-1");
        assertThat(hold.getState()).isEqualTo(EmergencyHoldState.ACTIVE);
        assertThat(hold.getReason()).isEqualTo("DETERMINISTIC_RULE");
        assertThat(hold.getHeldAt()).isNotNull();
        assertThat(hold.getClearedAt()).isNull();
    }

    @Test
    void failedHoldPersistenceKeepsCurrentInstanceFailClosed() {
        when(repository.save(any(EmergencyHold.class)))
            .thenThrow(new IllegalStateException("MySQL unavailable"));

        service.recordEmergency("patient-1", "MODEL_FLAG");

        assertThat(service.isBlocked("patient-1")).isTrue();
    }

    @Test
    void holdLookupUncertaintyFailsClosed() {
        when(repository.findByPatientId("patient-1"))
            .thenThrow(new IllegalStateException("MySQL unavailable"));

        assertThat(service.isBlocked("patient-1")).isTrue();
    }

    @Test
    void laterSafeTriageClearsDurableHoldAndRecordsClearance() {
        Instant safeStartedAt = Instant.parse("2026-11-26T10:00:00Z");
        EmergencyHold hold = EmergencyHold.active("patient-1", "MODEL_FLAG",
            Instant.parse("2026-11-26T09:00:00Z"));
        when(repository.clearIfEarlier(eq("patient-1"), eq(safeStartedAt), any()))
            .thenAnswer(invocation -> {
                hold.clear(Instant.now());
                return 1;
            });

        service.clearAfterSafeTriage("patient-1", safeStartedAt);

        assertThat(hold.getState()).isEqualTo(EmergencyHoldState.CLEARED);
        assertThat(hold.getClearedAt()).isAfterOrEqualTo(safeStartedAt);
        assertThat(hold.getClearanceReason()).isEqualTo("SAFE_TRIAGE_CONFIRMED");
        assertThat(service.isBlocked("patient-1")).isFalse();
        verify(repository).clearIfEarlier(eq("patient-1"), eq(safeStartedAt), any());
    }

    @Test
    void safeTriageDoesNotClearAnEmergencyRecordedAfterItStarted() {
        Instant safeStartedAt = Instant.parse("2026-11-26T10:00:00Z");
        EmergencyHold hold = EmergencyHold.active("patient-1", "MODEL_FLAG",
            Instant.parse("2026-11-26T10:00:01Z"));
        service.clearAfterSafeTriage("patient-1", safeStartedAt);

        assertThat(hold.getState()).isEqualTo(EmergencyHoldState.ACTIVE);
        assertThat(hold.getClearedAt()).isNull();
        verify(repository).clearIfEarlier(eq("patient-1"), eq(safeStartedAt), any());
    }

    @Test
    void safeTriageCanExplicitlyClearAnEarlierProcessLocalFailClosedMarker() {
        when(repository.save(any(EmergencyHold.class)))
            .thenThrow(new IllegalStateException("MySQL unavailable"));
        service.recordEmergency("patient-1", "DETERMINISTIC_RULE");
        assertThat(service.isBlocked("patient-1")).isTrue();
        when(repository.clearIfEarlier(eq("patient-1"), any(), any())).thenReturn(0);

        service.clearAfterSafeTriage("patient-1", Instant.now().plusSeconds(1));

        assertThat(service.isBlocked("patient-1")).isFalse();
    }
}
