package com.healbo.booking;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class EmergencyHoldService {
    private static final Logger logger = LoggerFactory.getLogger(EmergencyHoldService.class);

    private final EmergencyHoldRepository repository;
    private final Map<String, Instant> localFailClosedHolds = new ConcurrentHashMap<>();

    public EmergencyHoldService(EmergencyHoldRepository repository) {
        this.repository = repository;
    }

    public void recordEmergency(String patientId, String reason) {
        if (patientId == null || patientId.isBlank()) {
            return;
        }
        Instant heldAt = Instant.now();
        localFailClosedHolds.put(patientId, heldAt);
        try {
            int updated = repository.reactivateIfPresent(patientId, reason, heldAt);
            if (updated == 0) {
                EmergencyHold saved = repository.save(EmergencyHold.active(patientId, reason, heldAt));
                if (saved == null) {
                    throw new IllegalStateException("Emergency hold save returned no value");
                }
            }
            localFailClosedHolds.remove(patientId, heldAt);
        } catch (RuntimeException exception) {
            logger.warn("event=emergency_hold_persist_failed operation=TRIAGE failClosed=true");
        }
    }

    public boolean lockAndCheck(String patientId) {
        if (patientId == null || patientId.isBlank()) return true;
        var state = repository.lockState(patientId);
        return localFailClosedHolds.containsKey(patientId)
            || state.filter(value -> !"CLEARED".equals(value)).isPresent();
    }

    public boolean isBlocked(String patientId) {
        if (patientId == null || patientId.isBlank() || localFailClosedHolds.containsKey(patientId)) {
            return true;
        }
        try {
            return repository.findByPatientId(patientId)
                .map(hold -> hold.getState() == EmergencyHoldState.ACTIVE)
                .orElse(false);
        } catch (RuntimeException exception) {
            logger.warn("event=emergency_hold_lookup_failed operation=BOOKING failClosed=true");
            return true;
        }
    }

    public void clearAfterSafeTriage(String patientId, Instant safeTriageStartedAt) {
        if (patientId == null || patientId.isBlank() || safeTriageStartedAt == null) {
            return;
        }
        Instant localHeldAt = localFailClosedHolds.get(patientId);
        if (localHeldAt != null && localHeldAt.isAfter(safeTriageStartedAt)) {
            return;
        }
        try {
            repository.clearIfEarlier(patientId, safeTriageStartedAt, Instant.now());
            if (localHeldAt != null) {
                localFailClosedHolds.remove(patientId, localHeldAt);
            }
        } catch (RuntimeException exception) {
            logger.warn("event=emergency_hold_clear_failed operation=TRIAGE failClosed=true");
        }
    }
}
