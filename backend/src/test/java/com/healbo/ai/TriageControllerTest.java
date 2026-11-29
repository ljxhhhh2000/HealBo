package com.healbo.ai;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.common.ApiErrorWriter;
import com.healbo.common.GlobalExceptionHandler;
import com.healbo.conversation.ConversationRepository;
import com.healbo.conversation.TriageSessionRepository;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.identity.CurrentUser;
import com.healbo.security.AiRateLimiter;
import com.healbo.support.HandoffTicketService;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class TriageControllerTest {
    private final TriageService service = mock(TriageService.class);
    private final AiRateLimiter rateLimiter = mock(AiRateLimiter.class);
    private final MockMvc mvc = mvc();

    @Test
    void bindsMongoHexConversationIdAsStringWithoutLongConversion() throws Exception {
        when(rateLimiter.tryAcquire("synthetic-patient-1")).thenReturn(true);
        String conversationId = "507f1f77bcf86cd799439011";
        TriageResult expected = new TriageResult(
            List.of(1L), "ROUTINE", List.of("症状较轻"), List.of(), 0.8, false);
        when(service.evaluate("轻微咳嗽两天", conversationId, "synthetic-patient-1")).thenReturn(
            new TriageResponse(expected, null));

        mvc.perform(post("/api/triage/evaluate")
                .principal(authentication())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symptoms\":\"轻微咳嗽两天\",\"conversationId\":\"507f1f77bcf86cd799439011\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.result", org.hamcrest.Matchers.aMapWithSize(6)))
            .andExpect(jsonPath("$.result.departmentIds[0]").value(1))
            .andExpect(jsonPath("$.result.urgency").value("ROUTINE"))
            .andExpect(jsonPath("$.result.requiresEmergencyCare").value(false))
            .andExpect(jsonPath("$.handoffMessage").value(org.hamcrest.Matchers.nullValue()));

        verify(rateLimiter).tryAcquire("synthetic-patient-1");
        verify(service).evaluate("轻微咳嗽两天", conversationId, "synthetic-patient-1");
    }

    @Test
    void exposesHandoffAcknowledgmentAlongsideUnchangedTriageResult() throws Exception {
        when(rateLimiter.tryAcquire("synthetic-patient-1")).thenReturn(true);
        TriageResult expected = new TriageResult(
            List.of(), "EMERGENCY", List.of("请立即拨打 120"), List.of(), 1.0, true);
        String handoffMessage = "已记录人工协助工单，但不保证会有人工回复，也不保证响应时间。";
        when(service.evaluate("胸痛，请帮我联系人工", null, "synthetic-patient-1"))
            .thenReturn(new TriageResponse(expected, handoffMessage));

        mvc.perform(post("/api/triage/evaluate")
                .principal(authentication())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symptoms\":\"胸痛，请帮我联系人工\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.result", org.hamcrest.Matchers.aMapWithSize(6)))
            .andExpect(jsonPath("$.result.urgency").value("EMERGENCY"))
            .andExpect(jsonPath("$.handoffMessage").value(handoffMessage));
    }

    @Test
    void missingAuthenticationIsRejectedBeforeRateLimiterOrService() throws Exception {
        mvc.perform(post("/api/triage/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symptoms\":\"轻微咳嗽两天\"}"))
            .andExpect(status().isForbidden());

        verifyNoInteractions(rateLimiter, service);
    }

    @Test
    void rateLimitedPatientCannotInvokeTriageService() throws Exception {
        when(rateLimiter.tryAcquire("synthetic-patient-1")).thenReturn(false);

        mvc.perform(post("/api/triage/evaluate")
                .principal(authentication())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symptoms\":\"轻微咳嗽两天\"}"))
            .andExpect(status().isTooManyRequests())
            .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        verifyNoInteractions(service);
    }

    @Test
    void quotaExhaustedPatientStillReceivesDeterministicEmergencyGuidance() throws Exception {
        when(rateLimiter.tryAcquire("synthetic-patient-1")).thenReturn(false);
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService emergencyService = new TriageService(new EmergencyRuleEngine(), assistant,
            mock(DepartmentRepository.class), mock(ConversationRepository.class),
            mock(TriageSessionRepository.class), new SensitiveDataSanitizer(),
            mock(ModelCallLogger.class), mock(HandoffTicketService.class),
            mock(com.healbo.booking.EmergencyHoldService.class));
        MockMvc emergencyMvc = mvc(emergencyService);

        emergencyMvc.perform(post("/api/triage/evaluate")
                .principal(authentication())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symptoms\":\"severe chest pain\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.result.urgency").value("EMERGENCY"))
            .andExpect(jsonPath("$.result.requiresEmergencyCare").value(true))
            .andExpect(jsonPath("$.result.reasons[0]").value(org.hamcrest.Matchers.containsString("120")));

        verifyNoInteractions(assistant, rateLimiter);
    }

    @Test
    void blankSymptomsAreRejectedBeforeRateLimiterOrService() throws Exception {
        mvc.perform(post("/api/triage/evaluate")
                .principal(authentication())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symptoms\":\"   \"}"))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(rateLimiter, service);
    }

    private MockMvc mvc() {
        return mvc(service);
    }

    private MockMvc mvc(TriageService triageService) {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        return MockMvcBuilders.standaloneSetup(new TriageController(triageService, rateLimiter, new EmergencyRuleEngine()))
            .setControllerAdvice(new GlobalExceptionHandler(new ApiErrorWriter(objectMapper)))
            .build();
    }

    private static Authentication authentication() {
        CurrentUser user = new CurrentUser(
            "synthetic-patient-1", "synthetic-patient", "unused", Set.of("PATIENT"));
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }
}
