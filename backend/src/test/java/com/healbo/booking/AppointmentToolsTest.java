package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healbo.identity.CurrentUser;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class AppointmentToolsTest {
    private final AppointmentService service = mock(AppointmentService.class);
    private final CancellationService cancellations = mock(CancellationService.class);
    private final AppointmentTools tools = new AppointmentTools(service, cancellations);
    private final ScheduleView schedule = new ScheduleView(
        7L, 3L, LocalDate.of(2026, 11, 27), LocalTime.of(9, 0), LocalTime.of(9, 30),
        2, 0, ScheduleStatus.OPEN);

    @BeforeEach
    void authenticate() {
        CurrentUser patient = new CurrentUser("patient-1", "patient01", "unused", Set.of("PATIENT"));
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(patient, null, patient.getAuthorities()));
        MDC.put("traceId", "trace-tools");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        MDC.remove("traceId");
    }

    @Test
    void writeToolRejectsMissingPreviewToken() {
        AppointmentService standaloneService = mock(AppointmentService.class);
        AppointmentTools standaloneTools = new AppointmentTools(standaloneService);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken("patient-1", null, java.util.List.of())
        );

        assertThatThrownBy(() -> standaloneTools.submitConfirmedAppointment("", "key-1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("确认");
        verifyNoInteractions(standaloneService);
    }

    @Test
    void querySchedulesReturnsOnlyTheRequestedDepartmentAndDate() {
        when(service.queryBookableSchedules(3L, "2026-11-27")).thenReturn(List.of(schedule));

        assertThat(tools.querySchedules(3L, "2026-11-27")).containsExactly(schedule);

        verify(service).queryBookableSchedules(3L, "2026-11-27");
    }

    @Test
    void createsDraftForTheAuthenticatedPatientWithoutCreatingAnAppointment() {
        AppointmentPreview preview = new AppointmentPreview(
            7L, schedule, "patient-1", "server-issued-token", Instant.parse("2026-11-26T10:10:00Z"));
        when(service.preview("patient-1", 7L)).thenReturn(preview);

        assertThat(tools.createAppointmentDraft(7L)).isSameAs(preview);

        verify(service).preview("patient-1", 7L);
    }

    @Test
    void submitsOnlyWithServerIssuedPreviewTokenIdempotencyKeyAndCurrentTrace() {
        when(service.create("patient-1", "server-issued-token", "key-1", "trace-tools"))
            .thenReturn(appointment());

        assertThat(tools.submitConfirmedAppointment("server-issued-token", "key-1"))
            .isEqualTo(appointment());

        verify(service).create("patient-1", "server-issued-token", "key-1", "trace-tools");
    }

    @Test
    void submitRejectsMissingIdempotencyKeyBeforeAuthenticationOrServiceCalls() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> tools.submitConfirmedAppointment("server-issued-token", "  "))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("幂等键");

        verifyNoInteractions(service, cancellations);
    }

    @Test
    void writeToolsRejectMissingOrNonPatientAuthentication() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> tools.createAppointmentDraft(7L))
            .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> tools.submitConfirmedAppointment("server-issued-token", "key-1"))
            .isInstanceOf(AccessDeniedException.class);

        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken("patient-1", null, List.of()));
        assertThatThrownBy(() -> tools.cancelConfirmedAppointment(42L, "key-1"))
            .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(service, cancellations);
    }

    @Test
    void cancelsOnlyWithAppointmentIdIdempotencyKeyAndAuthenticatedPatient() {
        when(cancellations.cancel("patient-1", 42L, "cancel-key", "trace-tools"))
            .thenReturn(appointment());

        assertThat(tools.cancelConfirmedAppointment(42L, "cancel-key")).isEqualTo(appointment());

        verify(cancellations).cancel("patient-1", 42L, "cancel-key", "trace-tools");
        verifyNoInteractions(service);
    }

    @Test
    void cancelRejectsMissingIdempotencyKeyOrAppointmentBeforeServiceCalls() {
        assertThatThrownBy(() -> tools.cancelConfirmedAppointment(42L, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("幂等键");
        assertThatThrownBy(() -> tools.cancelConfirmedAppointment(null, "cancel-key"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("预约");

        verifyNoInteractions(service, cancellations);
    }

    private AppointmentView appointment() {
        return new AppointmentView(
            42L, "HB20261126SYNTHETIC0001", "patient-1", 7L, schedule,
            Instant.parse("2026-11-27T01:00:00Z"), AppointmentStatus.CONFIRMED,
            Instant.parse("2026-11-26T02:00:00Z"), null);
    }
}
