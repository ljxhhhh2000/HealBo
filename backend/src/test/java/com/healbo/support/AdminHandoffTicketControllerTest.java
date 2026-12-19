package com.healbo.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.booking.AuditDetails;
import com.healbo.booking.AuditService;
import com.healbo.common.ApiErrorWriter;
import com.healbo.common.GlobalExceptionHandler;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AdminHandoffTicketControllerTest {
    private final HandoffTicketService tickets = mock(HandoffTicketService.class);
    private final AuditService audit = mock(AuditService.class);
    private final MockMvc mvc = mvc();

    @BeforeEach
    void setUp() {
        HandoffTicket ticket = new HandoffTicket("synthetic-patient", "c1", "MODEL_FAILURE_AFTER_RETRY");
        ReflectionTestUtils.setField(ticket, "id", 7L);
        when(tickets.list()).thenReturn(List.of(ticket));
        when(tickets.resolve(7L, null, null)).thenAnswer(invocation -> {
            ticket.resolve(null, null);
            return ticket;
        });
    }

    @Test
    void listsTicketsAndResolvesById() throws Exception {
        mvc.perform(get("/api/admin/handoff-tickets"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(7))
            .andExpect(jsonPath("$[0].status").value("OPEN"));

        mvc.perform(post("/api/admin/handoff-tickets/7/resolve")
                .contentType(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("RESOLVED"))
            .andExpect(jsonPath("$.resolvedAt").isNotEmpty());
        verify(tickets).resolve(7L, null, null);
        verify(audit).currentSuccess(org.mockito.ArgumentMatchers.eq("HANDOFF_RESOLVE"),
            org.mockito.ArgumentMatchers.eq("HANDOFF_TICKET"), org.mockito.ArgumentMatchers.eq("7"),
            any(AuditDetails.class));
    }

    @Test
    void returnsNotFoundContractForMissingTicket() throws Exception {
        when(tickets.resolve(99L, null, null)).thenThrow(new NoSuchElementException("Handoff ticket not found"));

        mvc.perform(post("/api/admin/handoff-tickets/99/resolve")
                .contentType(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void declaresAdminOnlyMethodSecurity() {
        PreAuthorize authorization = AdminHandoffTicketController.class.getAnnotation(PreAuthorize.class);

        org.assertj.core.api.Assertions.assertThat(authorization).isNotNull();
        org.assertj.core.api.Assertions.assertThat(authorization.value()).isEqualTo("hasRole('ADMIN')");
    }

    private MockMvc mvc() {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        return MockMvcBuilders.standaloneSetup(new AdminHandoffTicketController(tickets, audit))
            .setControllerAdvice(new GlobalExceptionHandler(new ApiErrorWriter(objectMapper)))
            .build();
    }
}
