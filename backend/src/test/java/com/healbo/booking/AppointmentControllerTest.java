package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.healbo.common.ApiErrorWriter;
import com.healbo.config.SecurityConfig;
import com.healbo.identity.CurrentUser;
import com.healbo.identity.CustomUserDetailsService;
import com.healbo.identity.SessionActivityFilter;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(AppointmentController.class)
@Import({SecurityConfig.class, ApiErrorWriter.class})
class AppointmentControllerTest {
    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AppointmentService appointments;

    @MockitoBean
    private CancellationService cancellations;

    @MockitoBean
    private CustomUserDetailsService userDetailsService;

    @Test
    void previewUsesAuthenticatedPatientIdentity() throws Exception {
        ScheduleView schedule = new ScheduleView(
            7L, 3L, LocalDate.of(2026, 11, 25), LocalTime.of(9, 0), LocalTime.of(9, 30),
            2, 0, ScheduleStatus.OPEN);
        when(appointments.preview("patient-current", 7L)).thenReturn(new AppointmentPreview(
            7L, schedule, "patient-current", "signed-token", Instant.parse("2026-11-24T10:10:00Z")));

        mvc.perform(post("/api/appointments/preview")
                .param("scheduleId", "7")
                .with(patientSession())
                .with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.patientId").value("patient-current"))
            .andExpect(jsonPath("$.scheduleId").value(7))
            .andExpect(jsonPath("$.previewToken").value("signed-token"))
            .andExpect(jsonPath("$.expiresAt").value("2026-11-24T10:10:00Z"));

        verify(appointments).preview("patient-current", 7L);
    }

    @Test
    void createUsesAuthenticatedPatientAndRequiredIdempotencyAndTraceHeaders() throws Exception {
        ScheduleView schedule = new ScheduleView(
            7L, 3L, LocalDate.of(2026, 11, 25), LocalTime.of(9, 0), LocalTime.of(9, 30),
            2, 1, ScheduleStatus.FULL);
        when(appointments.create("patient-current", "signed-token", "key-1", "trace-1"))
            .thenReturn(new AppointmentView(
                42L, "HB20261124ABCDEF123456", "patient-current", 7L, schedule,
                Instant.parse("2026-11-25T01:00:00Z"),
                AppointmentStatus.CONFIRMED, Instant.parse("2026-11-24T01:00:00Z"), null));

        mvc.perform(post("/api/me/appointments")
                .header("Idempotency-Key", "key-1")
                .header("X-Trace-Id", "trace-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"previewToken\":\"signed-token\",\"patientId\":\"spoofed-patient\"}")
                .with(patientSession())
                .with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(42))
            .andExpect(jsonPath("$.patientId").value("patient-current"))
            .andExpect(jsonPath("$.startsAt").value("2026-11-25T01:00:00Z"));

        verify(appointments).create("patient-current", "signed-token", "key-1", "trace-1");
    }

    @Test
    void createRejectsMissingIdempotencyKeyBeforeCallingService() throws Exception {
        mvc.perform(post("/api/me/appointments")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"previewToken\":\"signed-token\"}")
                .with(patientSession())
                .with(csrf()))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(appointments);
    }

    @Test
    void createRejectsBlankPreviewTokenBeforeCallingService() throws Exception {
        mvc.perform(post("/api/me/appointments")
                .header("Idempotency-Key", "key-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"previewToken\":\"  \"}")
                .with(patientSession())
                .with(csrf()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        verifyNoInteractions(appointments);
    }

    @Test
    void listUsesAuthenticatedPatientIdentity() throws Exception {
        when(appointments.list("patient-current")).thenReturn(List.of(appointmentView()));

        mvc.perform(get("/api/me/appointments").with(patientSession()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(42))
            .andExpect(jsonPath("$[0].patientId").value("patient-current"))
            .andExpect(jsonPath("$[0].startsAt").value("2026-11-25T01:00:00Z"));

        verify(appointments).list("patient-current");
    }

    @Test
    void detailUsesOwnershipScopedServiceLookup() throws Exception {
        when(appointments.get("patient-current", 42L)).thenReturn(appointmentView());

        mvc.perform(get("/api/me/appointments/42").with(patientSession()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.appointmentNo").value("HB20261124ABCDEF123456"))
            .andExpect(jsonPath("$.startsAt").value("2026-11-25T01:00:00Z"));

        verify(appointments).get("patient-current", 42L);
    }

    @Test
    void detailReturnsNotFoundForAnotherPatientsAppointment() throws Exception {
        when(appointments.get("patient-current", 42L)).thenThrow(
            new ResponseStatusException(HttpStatus.NOT_FOUND, "预约不存在"));

        mvc.perform(get("/api/me/appointments/42").with(patientSession()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.message").value("预约不存在"));
    }

    @Test
    void cancelUsesAuthenticatedPatientAndRequiredIdempotencyAndTraceHeaders() throws Exception {
        when(cancellations.cancel("patient-current", 42L, "key-1", "trace-1"))
            .thenReturn(appointmentView());

        mvc.perform(post("/api/me/appointments/42/cancel")
                .header("Idempotency-Key", "key-1")
                .header("X-Trace-Id", "trace-1")
                .with(patientSession())
                .with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(42))
            .andExpect(jsonPath("$.startsAt").value("2026-11-25T01:00:00Z"));

        verify(cancellations).cancel("patient-current", 42L, "key-1", "trace-1");
    }

    @Test
    void cancelRejectsMissingIdempotencyKeyBeforeCallingServices() throws Exception {
        mvc.perform(post("/api/me/appointments/42/cancel")
                .with(patientSession())
                .with(csrf()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        verifyNoInteractions(appointments, cancellations);
    }

    @Test
    @WithMockUser(roles = "DOCTOR")
    void doctorCannotListDetailOrCancelPatientAppointments() throws Exception {
        mvc.perform(get("/api/me/appointments").with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get("/api/me/appointments/42").with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/api/me/appointments/42/cancel")
                .header("Idempotency-Key", "key-1")
                .with(csrf()))
            .andExpect(status().isForbidden());

        verifyNoInteractions(appointments, cancellations);
    }

    @Test
    void anonymousAppointmentListIsUnauthorized() throws Exception {
        mvc.perform(get("/api/me/appointments")).andExpect(status().isUnauthorized());
        verifyNoInteractions(appointments, cancellations);
    }

    @Test
    @WithMockUser(roles = "DOCTOR")
    void doctorCannotUsePatientBookingEndpoints() throws Exception {
        mvc.perform(post("/api/appointments/preview")
                .param("scheduleId", "7")
                .with(csrf()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(appointments);
    }

    @Test
    void anonymousPreviewIsUnauthorized() throws Exception {
        mvc.perform(post("/api/appointments/preview")
                .param("scheduleId", "7")
                .with(csrf()))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        verifyNoInteractions(appointments);
    }

    @Test
    void emergencyGateReturnsStableConflictCode() throws Exception {
        when(appointments.preview("patient-current", 7L))
            .thenThrow(new AppointmentService.EmergencyCareRequiredException());

        mvc.perform(post("/api/appointments/preview")
                .param("scheduleId", "7")
                .with(patientSession())
                .with(csrf()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("EMERGENCY_CARE_REQUIRED"))
            .andExpect(jsonPath("$.message").value("请先线下急诊就医"));
    }

    @Test
    void jdbcConnectionFailureReturnsStableServiceUnavailableContract() throws Exception {
        assertBookingFailure(
            new CannotGetJdbcConnectionException("jdbc host=jdbc-secret"),
            503, "SERVICE_UNAVAILABLE", "Service temporarily unavailable");
    }

    @Test
    void transactionAcquisitionFailureReturnsStableServiceUnavailableContract() throws Exception {
        assertBookingFailure(
            new CannotCreateTransactionException("connection pool=database-secret"),
            503, "SERVICE_UNAVAILABLE", "Service temporarily unavailable");
    }

    @Test
    void dataAccessFailureReturnsStableServiceUnavailableContract() throws Exception {
        assertBookingFailure(
            new DataAccessException("repository sql=select-secret") { },
            503, "SERVICE_UNAVAILABLE", "Service temporarily unavailable");
    }

    @Test
    void integrityViolationReturnsStableConflictContract() throws Exception {
        assertBookingFailure(
            new DataIntegrityViolationException("uk_appointment_active_booking"),
            409, "CONFLICT", "Request conflicts with existing data");
    }

    private void assertBookingFailure(
            RuntimeException failure,
            int expectedStatus,
            String expectedCode,
            String expectedMessage
    ) throws Exception {
        when(appointments.create("patient-current", "signed-token", "key-1", "trace-1"))
            .thenThrow(failure);

        MvcResult result = mvc.perform(post("/api/me/appointments")
                .header("Idempotency-Key", "key-1")
                .header(ApiErrorWriter.TRACE_HEADER, "trace-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"previewToken\":\"signed-token\"}")
                .with(patientSession())
                .with(csrf()))
            .andExpect(status().is(expectedStatus))
            .andExpect(header().string(ApiErrorWriter.TRACE_HEADER, "trace-1"))
            .andExpect(jsonPath("$.code").value(expectedCode))
            .andExpect(jsonPath("$.message").value(expectedMessage))
            .andExpect(jsonPath("$.traceId").value("trace-1"))
            .andExpect(jsonPath("$.timestamp").exists())
            .andExpect(jsonPath("$.fieldErrors").doesNotExist())
            .andReturn();

        assertThat(result.getResponse().getContentAsString())
            .doesNotContain(failure.getMessage());
    }

    private static AppointmentView appointmentView() {
        ScheduleView schedule = new ScheduleView(
            7L, 3L, LocalDate.of(2026, 11, 25), LocalTime.of(9, 0), LocalTime.of(9, 30),
            2, 1, ScheduleStatus.FULL);
        return new AppointmentView(
            42L, "HB20261124ABCDEF123456", "patient-current", 7L, schedule,
            Instant.parse("2026-11-25T01:00:00Z"),
            AppointmentStatus.CONFIRMED, Instant.parse("2026-11-24T01:00:00Z"), null);
    }

    private RequestPostProcessor patientSession() {
        when(userDetailsService.sessionValid(any(CurrentUser.class))).thenReturn(true);
        return request -> {
            request.getSession().setAttribute(SessionActivityFilter.LAST_ACTION, System.currentTimeMillis());
            return user(currentPatient()).postProcessRequest(request);
        };
    }

    private static CurrentUser currentPatient() {
        return new CurrentUser("patient-current", "patient01", "unused", Set.of("PATIENT"));
    }
}
