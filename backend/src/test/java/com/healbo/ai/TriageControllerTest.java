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
    void authenticatedPatientCanEvaluateWithOptionalConversation() throws Exception {
        when(rateLimiter.tryAcquire("synthetic-patient-1")).thenReturn(true);
        TriageResult expected = new TriageResult(
            List.of(1L), "ROUTINE", List.of("症状较轻"), List.of(), 0.8, false);
        when(service.evaluate("轻微咳嗽两天", 12L, "synthetic-patient-1")).thenReturn(expected);

        mvc.perform(post("/api/triage/evaluate")
                .principal(authentication())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symptoms\":\"轻微咳嗽两天\",\"conversationId\":12}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.departmentIds[0]").value(1))
            .andExpect(jsonPath("$.urgency").value("ROUTINE"))
            .andExpect(jsonPath("$.requiresEmergencyCare").value(false));

        verify(rateLimiter).tryAcquire("synthetic-patient-1");
        verify(service).evaluate("轻微咳嗽两天", 12L, "synthetic-patient-1");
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
            mock(DepartmentRepository.class), mock(TriageSessionRepository.class), new SensitiveDataSanitizer(),
            mock(ModelCallLogger.class), mock(HandoffTicketService.class));
        MockMvc emergencyMvc = mvc(emergencyService);

        emergencyMvc.perform(post("/api/triage/evaluate")
                .principal(authentication())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symptoms\":\"severe chest pain\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.urgency").value("EMERGENCY"))
            .andExpect(jsonPath("$.requiresEmergencyCare").value(true))
            .andExpect(jsonPath("$.reasons[0]").value(org.hamcrest.Matchers.containsString("120")));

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
