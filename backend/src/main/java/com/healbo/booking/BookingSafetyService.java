package com.healbo.booking;

import com.healbo.conversation.TriageSessionDocument;
import com.healbo.conversation.TriageSessionRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class BookingSafetyService {
    private static final Logger logger = LoggerFactory.getLogger(BookingSafetyService.class);

    private final EmergencyHoldService emergencyHolds;
    private final TriageSessionRepository triageSessions;

    public BookingSafetyService(EmergencyHoldService emergencyHolds, TriageSessionRepository triageSessions) {
        this.emergencyHolds = emergencyHolds;
        this.triageSessions = triageSessions;
    }

    public boolean blockedAtCommit(String patientId) {
        return emergencyHolds.lockAndCheck(patientId) || latestTriageBlocks(patientId);
    }

    public boolean isEmergencyBlocked(String patientId) {
        if (emergencyHolds.isBlocked(patientId)) {
            return true;
        }
        return latestTriageBlocks(patientId);
    }

    private boolean latestTriageBlocks(String patientId) {
        try {
            List<TriageSessionDocument> latest = triageSessions
                .findByPatientIdOrderByCreatedAtDesc(patientId);
            return !latest.isEmpty()
                && latest.getFirst().getResult() != null
                && latest.getFirst().getResult().requiresEmergencyCare();
        } catch (RuntimeException exception) {
            logger.warn("event=triage_safety_lookup_failed operation=BOOKING failClosed=true");
            return true;
        }
    }
}
