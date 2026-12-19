package com.healbo.support;

import com.healbo.booking.AuditDetails;
import com.healbo.booking.AuditService;
import java.util.List;
import com.healbo.identity.CurrentUser;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.RequestBody;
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

    public record ResolveRequest(HandoffTicket.Resolution resolution) {}

    @PostMapping("/{id}/resolve")
    public HandoffTicket resolve(@PathVariable Long id, Authentication authentication,
                                 @RequestBody(required = false) ResolveRequest request) {
        String actor = authentication != null && authentication.getPrincipal() instanceof CurrentUser user
            ? user.id() : null;
        try {
            HandoffTicket ticket = tickets.resolve(id, actor, request == null ? null : request.resolution());
            audit.currentSuccess("HANDOFF_RESOLVE", "HANDOFF_TICKET", String.valueOf(id),
                AuditDetails.reason("RESOLVED"));
            return ticket;
        } catch (RuntimeException exception) {
            audit.currentFailure("HANDOFF_RESOLVE", "HANDOFF_TICKET", String.valueOf(id),
                AuditDetails.reason("FAILURE"));
            throw exception;
        }
    }
}
