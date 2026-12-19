package com.healbo.support;

import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HandoffTicketService {
    private static final int MAX_REASON_LENGTH = 100;

    private final HandoffTicketRepository repository;

    public HandoffTicketService(HandoffTicketRepository repository) {
        this.repository = repository;
    }

    public HandoffTicket create(String patientId, String conversationId, String reason) {
        String normalizedPatientId = required(patientId, "Patient ID is required");
        String normalizedConversationId = optional(conversationId);
        String normalizedReason = required(reason, "Handoff reason is required");
        if (normalizedReason.length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException("Handoff reason is too long");
        }
        return repository.save(new HandoffTicket(
            normalizedPatientId, normalizedConversationId, normalizedReason));
    }

    public List<HandoffTicket> list() {
        return repository.findAllByOrderByCreatedAtDescIdDesc();
    }

    @Transactional
    public HandoffTicket resolve(Long id, String actor, HandoffTicket.Resolution outcome) {
        HandoffTicket ticket = repository.findLockedById(id)
            .orElseThrow(() -> new NoSuchElementException("Handoff ticket not found"));
        if (ticket.getStatus() == HandoffTicket.Status.RESOLVED) {
            return ticket;
        }
        ticket.resolve(actor, outcome);
        return repository.save(ticket);
    }

    private static String required(String value, String message) {
        String normalized = optional(value);
        if (normalized == null) {
            throw new IllegalArgumentException(message);
        }
        return normalized;
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
