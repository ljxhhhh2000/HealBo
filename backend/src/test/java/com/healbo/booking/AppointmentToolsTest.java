package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.identity.CurrentUser;
import dev.langchain4j.agent.tool.Tool;
import java.lang.reflect.Method;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class AppointmentToolsTest {
    private final AppointmentService service = mock(AppointmentService.class);
    private final AuditService audit = mock(AuditService.class);
    private final AppointmentTools tools = new AppointmentTools(service, audit);
    private final ScheduleView schedule = new ScheduleView(
        7L, 3L, LocalDate.of(2026, 11, 27), LocalTime.of(9, 0), LocalTime.of(9, 30),
        2, 0, ScheduleStatus.OPEN);
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void authenticate() {
        authenticateAs("patient-1", Set.of("PATIENT"));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void exposesOnlyScheduleQueryAndDraftTools() {
        assertThat(List.of(AppointmentTools.class.getDeclaredMethods())
            .stream()
            .filter(method -> method.isAnnotationPresent(Tool.class))
            .map(Method::getName))
            .containsExactlyInAnyOrder("querySchedules", "createAppointmentDraft");
    }

    @Test
    void draftingAloneCannotCreateOrCancelAnAppointment() {
        when(service.queryBookableSchedules(3L, "2026-11-27")).thenReturn(List.of(schedule));
        when(service.preview("patient-1", 7L)).thenReturn(preview());

        tools.querySchedules(3L, "2026-11-27");
        tools.createAppointmentDraft(7L);

        verify(service).queryBookableSchedules(3L, "2026-11-27");
        verify(service).preview("patient-1", 7L);
        verify(service, never()).create(anyString(), anyString(), anyString(), anyString());
        verifyNoMoreInteractions(service);
    }

    @Test
    void noModelVisibleToolResultContainsTheSignedPreviewToken() throws Exception {
        when(service.queryBookableSchedules(3L, "2026-11-27")).thenReturn(List.of(schedule));
        when(service.preview("patient-1", 7L)).thenReturn(preview());

        Object schedules = tools.querySchedules(3L, "2026-11-27");
        AppointmentDraftView draft = tools.createAppointmentDraft(7L);

        assertThat(objectMapper.writeValueAsString(List.of(schedules, draft)))
            .doesNotContain("server-issued-token", "previewToken");
        JsonNode draftJson = objectMapper.valueToTree(draft);
        assertThat(draftJson.get("scheduleId").asLong()).isEqualTo(7L);
        assertThat(draftJson.get("patientId").asText()).isEqualTo("patient-1");
        assertThat(draftJson.has("expiresAt")).isTrue();
        assertThat(draftJson.get("schedule").get("id").asLong()).isEqualTo(7L);
    }

    @Test
    void querySchedulesReturnsOnlyTheRequestedDepartmentAndDate() {
        when(service.queryBookableSchedules(3L, "2026-11-27")).thenReturn(List.of(schedule));

        assertThat(tools.querySchedules(3L, "2026-11-27")).containsExactly(schedule);

        verify(service).queryBookableSchedules(3L, "2026-11-27");
    }

    @Test
    void createsTokenFreeDraftForTheAuthenticatedPatient() {
        when(service.preview("patient-1", 7L)).thenReturn(preview());

        AppointmentDraftView draft = tools.createAppointmentDraft(7L);

        JsonNode draftJson = objectMapper.valueToTree(draft);
        JsonNode expectedJson = objectMapper.valueToTree(java.util.Map.of(
            "scheduleId", 7L,
            "schedule", schedule,
            "patientId", "patient-1",
            "expiresAt", Instant.parse("2026-11-26T10:10:00Z")
        ));
        assertThat(draftJson).isEqualTo(expectedJson);
        verify(service).preview("patient-1", 7L);
        verify(audit).currentSuccess(eq("TOOL_CALL"), eq("SCHEDULE"), eq("7"), any(AuditDetails.class));
    }

    @Test
    void allowsAdminPrincipalToCreateDraft() {
        authenticateAs("admin-1", Set.of("ADMIN"));
        when(service.preview("admin-1", 7L)).thenReturn(preview());

        assertThat(tools.createAppointmentDraft(7L)).isNotNull();

        verify(service).preview("admin-1", 7L);
    }

    @Test
    void rejectsPrincipalWithoutPatientOrAdminRole() {
        authenticateAs("staff-1", Set.of("STAFF"));

        assertThatThrownBy(() -> tools.createAppointmentDraft(7L))
            .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void rejectsBlankCurrentUserId(String patientId) {
        authenticateAs(patientId, Set.of("PATIENT"));

        assertThatThrownBy(() -> tools.createAppointmentDraft(7L))
            .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(service);
    }

    @Test
    void draftRejectsMissingOrNonCurrentUserAuthentication() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> tools.createAppointmentDraft(7L))
            .isInstanceOf(AccessDeniedException.class);

        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken("patient-1", null, List.of()));
        assertThatThrownBy(() -> tools.createAppointmentDraft(7L))
            .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(service);
    }

    private void authenticateAs(String id, Set<String> roles) {
        CurrentUser user = new CurrentUser(id, "unused", "unused", roles);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private AppointmentPreview preview() {
        return new AppointmentPreview(
            7L, schedule, "patient-1", "server-issued-token", Instant.parse("2026-11-26T10:10:00Z"));
    }
}
