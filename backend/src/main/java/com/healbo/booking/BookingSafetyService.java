package com.healbo.booking;

import com.healbo.conversation.TriageSessionDocument;
import com.healbo.conversation.TriageSessionRepository;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class BookingSafetyService {
    private final TriageSessionRepository triageSessions;

    public BookingSafetyService(TriageSessionRepository triageSessions) {
        this.triageSessions = triageSessions;
    }

    public boolean isEmergencyBlocked(String patientId) {
        List<TriageSessionDocument> latest = triageSessions
            .findByPatientIdOrderByCreatedAtDesc(patientId);
        return !latest.isEmpty()
            && latest.getFirst().getResult() != null
            && latest.getFirst().getResult().requiresEmergencyCare();
    }
}
