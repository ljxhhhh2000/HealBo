package com.healbo.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class HandoffTicketServiceTest {
    private final HandoffTicketRepository repository = mock(HandoffTicketRepository.class);
    private final HandoffTicketService service = new HandoffTicketService(repository);

    @BeforeEach
    void setUp() {
        when(repository.save(any(HandoffTicket.class))).thenAnswer(invocation -> {
            HandoffTicket ticket = invocation.getArgument(0);
            ReflectionTestUtils.setField(ticket, "id", 42L);
            return ticket;
        });
    }

    @Test
    void createsOpenTicketWithSafeReasonAndCreationTimestamp() {
        Instant before = Instant.now();

        HandoffTicket ticket = service.create("synthetic-patient", "synthetic-conversation", "MODEL_FAILURE_AFTER_RETRY");

        assertThat(ticket.getId()).isEqualTo(42L);
        assertThat(ticket.getPatientId()).isEqualTo("synthetic-patient");
        assertThat(ticket.getConversationId()).isEqualTo("synthetic-conversation");
        assertThat(ticket.getReason()).isEqualTo("MODEL_FAILURE_AFTER_RETRY");
        assertThat(ticket.getStatus()).isEqualTo(HandoffTicket.Status.OPEN);
        assertThat(ticket.getCreatedAt()).isBetween(before, Instant.now());
        assertThat(ticket.getResolvedAt()).isNull();
        verify(repository).save(ticket);
    }

    @Test
    void listsTicketsNewestFirstThroughRepository() {
        List<HandoffTicket> expected = List.of(new HandoffTicket("synthetic-patient", null, "STAFF_REQUEST"));
        when(repository.findAllByOrderByCreatedAtDescIdDesc()).thenReturn(expected);

        assertThat(service.list()).isEqualTo(expected);
        verify(repository).findAllByOrderByCreatedAtDescIdDesc();
    }

    @Test
    void resolvesOpenTicketAndRecordsResolutionTimestamp() {
        HandoffTicket ticket = new HandoffTicket("synthetic-patient", "c1", "STAFF_REQUEST");
        ReflectionTestUtils.setField(ticket, "id", 7L);
        when(repository.findLockedById(7L)).thenReturn(Optional.of(ticket));
        Instant before = Instant.now();

        HandoffTicket resolved = service.resolve(7L, "admin-a", HandoffTicket.Resolution.ANSWERED);
        Instant resolvedAt = resolved.getResolvedAt();

        assertThat(resolved.getStatus()).isEqualTo(HandoffTicket.Status.RESOLVED);
        assertThat(resolvedAt).isBetween(before, Instant.now());
        assertThat(service.resolve(7L, "admin-b", HandoffTicket.Resolution.DUPLICATE).getResolvedAt()).isEqualTo(resolvedAt);
        assertThat(resolved.getResolvedBy()).isEqualTo("admin-a");
        assertThat(resolved.getResolution()).isEqualTo(HandoffTicket.Resolution.ANSWERED);
        verify(repository).save(ticket);
    }

    @Test
    void rejectsMissingTicketWithStableNotFoundMessage() {
        when(repository.findLockedById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolve(99L, "admin", null))
            .isInstanceOf(NoSuchElementException.class)
            .hasMessage("Handoff ticket not found");
    }

    @Test
    void rejectsMissingIdentityAndOversizedReasonBeforePersistence() {
        assertThatThrownBy(() -> service.create(" ", "c1", "STAFF_REQUEST"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create("synthetic-patient", "c1", " "))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create("synthetic-patient", "c1", "x".repeat(101)))
            .isInstanceOf(IllegalArgumentException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void normalizesMissingConversationIdToNull() {
        HandoffTicket ticket = service.create("synthetic-patient", " ", "STAFF_REQUEST");

        assertThat(ticket.getConversationId()).isNull();
    }
}
