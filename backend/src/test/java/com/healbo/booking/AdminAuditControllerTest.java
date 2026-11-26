package com.healbo.booking;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.common.ApiErrorWriter;
import com.healbo.config.SecurityConfig;
import com.healbo.identity.CustomUserDetailsService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AdminAuditController.class)
@Import({SecurityConfig.class, ApiErrorWriter.class})
class AdminAuditControllerTest {
    private static final Instant FROM = Instant.parse("2026-11-24T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-11-25T00:00:00Z");

    @MockitoBean
    private AuditLogRepository auditLogs;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CustomUserDetailsService userDetailsService;

    @BeforeEach
    void setUp() {
        AuditLog record = AuditLog.success(
            "trace-1", "synthetic-admin", "APPOINTMENT_CREATE", "APPOINTMENT",
            "42", new ObjectMapper().createObjectNode()
                .put("prompt", "raw model prompt must not leak")
                .put("passwordHash", "password-hash-must-not-leak"));
        ReflectionTestUtils.setField(record, "id", 7L);
        ReflectionTestUtils.setField(record, "createdAt", Instant.parse("2026-11-24T10:00:00Z"));
        when(auditLogs.findLatest("APPOINTMENT_CREATE", FROM, TO))
            .thenReturn(List.of(record));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminGetsLatestMatchingAuditRecordsWithoutSensitiveDetails() throws Exception {
        mvc.perform(get("/api/admin/audit")
                .param("action", "APPOINTMENT_CREATE")
                .param("from", FROM.toString())
                .param("to", TO.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(7))
            .andExpect(jsonPath("$[0].traceId").value("trace-1"))
            .andExpect(jsonPath("$[0].actorId").value("synthetic-admin"))
            .andExpect(jsonPath("$[0].action").value("APPOINTMENT_CREATE"))
            .andExpect(jsonPath("$[0].targetType").value("APPOINTMENT"))
            .andExpect(jsonPath("$[0].targetId").value("42"))
            .andExpect(jsonPath("$[0].result").value("SUCCESS"))
            .andExpect(jsonPath("$[0].detailJson").doesNotExist())
            .andExpect(content().string(org.hamcrest.Matchers.not(
                org.hamcrest.Matchers.containsString("raw model prompt"))))
            .andExpect(content().string(org.hamcrest.Matchers.not(
                org.hamcrest.Matchers.containsString("password-hash"))));

        verify(auditLogs).findLatest("APPOINTMENT_CREATE", FROM, TO);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanQueryWithoutOptionalFilters() throws Exception {
        when(auditLogs.findLatest(eq(null), any(), any())).thenReturn(List.of());

        mvc.perform(get("/api/admin/audit"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientAccessReturns403WithoutReadingAuditRecords() throws Exception {
        mvc.perform(get("/api/admin/audit"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(auditLogs);
    }

    @Test
    void anonymousAccessReturns401WithoutReadingAuditRecords() throws Exception {
        mvc.perform(get("/api/admin/audit"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        verifyNoInteractions(auditLogs);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void reversedDateRangeReturns400() throws Exception {
        mvc.perform(get("/api/admin/audit")
                .param("from", TO.toString())
                .param("to", FROM.toString()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
            .andExpect(jsonPath("$.message").value("to must not be before from"));

        verifyNoInteractions(auditLogs);
    }

}
