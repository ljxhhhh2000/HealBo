package com.healbo.support;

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

    public AdminHandoffTicketController(HandoffTicketService tickets) {
        this.tickets = tickets;
    }

    @GetMapping
    public List<HandoffTicket> list() {
        return tickets.list();
    }

    @PostMapping("/{id}/resolve")
    public HandoffTicket resolve(@PathVariable Long id) {
        return tickets.resolve(id);
    }
}
