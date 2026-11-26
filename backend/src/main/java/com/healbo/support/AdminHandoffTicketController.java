package com.healbo.support;

import com.healbo.booking.AuditDetails;
import com.healbo.booking.AuditService;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/handoff-tickets")
@PreAuthorize("hasRole('ADMIN')")
public class AdminHandoffTicketController {
    private final HandoffTicketService tickets;
    private final AuditService audit;

    public AdminHandoffTicketController(HandoffTicketService tickets, AuditService audit) {
        this.tickets = tickets;
        this.audit = audit;
    }

    @GetMapping
    public List<HandoffTicket> list() {
        return tickets.list();
    }

    @PostMapping("/{id}/resolve")
    public HandoffTicket resolve(@PathVariable Long id) {
        try {
            HandoffTicket ticket = tickets.resolve(id);
            audit.currentSuccess("HANDOFF_RESOLVE", "HANDOFF_TICKET", String.valueOf(id),
                new AuditDetails(null, null, null, null, null, null, "RESOLVED",
                    null, null, null, null));
            return ticket;
        } catch (RuntimeException exception) {
            audit.currentFailure("HANDOFF_RESOLVE", "HANDOFF_TICKET", String.valueOf(id),
                new AuditDetails(null, null, null, null, null, null, "FAILURE",
                    null, null, null, null));
            throw exception;
        }
    }
}
