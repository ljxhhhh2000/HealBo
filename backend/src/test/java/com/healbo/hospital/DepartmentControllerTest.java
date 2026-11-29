package com.healbo.hospital;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.booking.AuditService;
import com.healbo.common.ApiErrorWriter;
import com.healbo.config.SecurityConfig;
import com.healbo.identity.CustomUserDetailsService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@WebMvcTest({DepartmentController.class, DoctorController.class, AdminHospitalController.class})
@Import({SecurityConfig.class, ApiErrorWriter.class})
class DepartmentControllerTest {
    private static final String TRACE_HEADER = ApiErrorWriter.TRACE_HEADER;
    private static final String TRACE_VALUE = "department-duplicate-trace";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private DepartmentRepository departments;

    @MockitoBean
    private DoctorRepository doctors;

    @MockitoBean
    private AuditService auditService;

    @MockitoBean
    private CustomUserDetailsService userDetailsService;

    @Test
    void anonymousDepartmentListIsUnauthorized() throws Exception {
        mvc.perform(get("/api/departments"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void authenticatedDepartmentListReturnsActiveDepartmentViews() throws Exception {
        Department department = department(3L, "内科", "内科门诊");
        when(departments.findAllByActiveTrueOrderByNameAsc()).thenReturn(List.of(department));

        mvc.perform(get("/api/departments"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(3))
            .andExpect(jsonPath("$[0].name").value("内科"))
            .andExpect(jsonPath("$[0].description").value("内科门诊"))
            .andExpect(jsonPath("$[0].active").value(true))
            .andExpect(jsonPath("$[0].createdAt").doesNotExist())
            .andExpect(jsonPath("$[0].updatedAt").doesNotExist());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCreatesDepartmentAndReturnsCreatedView() throws Exception {
        when(departments.save(any(Department.class))).thenAnswer(invocation -> {
            Department department = invocation.getArgument(0);
            ReflectionTestUtils.setField(department, "id", 11L);
            return department;
        });

        mvc.perform(post("/api/admin/departments")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"外科\",\"description\":\"外科门诊\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(11))
            .andExpect(jsonPath("$.name").value("外科"))
            .andExpect(jsonPath("$.description").value("外科门诊"))
            .andExpect(jsonPath("$.active").value(true));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotCreateDepartment() throws Exception {
        mvc.perform(post("/api/admin/departments")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"外科\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void blankDepartmentNameIsRejectedByValidation() throws Exception {
        mvc.perform(post("/api/admin/departments")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\" \"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.fieldErrors.name").isNotEmpty());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void duplicateDepartmentNameReturnsStableConflictError() throws Exception {
        when(departments.save(any(Department.class)))
            .thenThrow(new DataIntegrityViolationException("uk_department_name"));

        MvcResult result = mvc.perform(post("/api/admin/departments")
                .with(csrf())
                .header(TRACE_HEADER, TRACE_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"内科\"}"))
            .andExpect(status().isConflict())
            .andReturn();

        JsonNode error = assertApiError(result, 409, "DUPLICATE_RESOURCE");
        assertThat(error.path("message").asText()).isEqualTo("Department name already exists");
        assertThat(error.path("traceId").asText()).isEqualTo(TRACE_VALUE);
    }

    private Department department(Long id, String name, String description) {
        Department department = new Department(name, description);
        ReflectionTestUtils.setField(department, "id", id);
        return department;
    }

    private JsonNode assertApiError(MvcResult result, int expectedStatus, String expectedCode)
            throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        JsonNode error = objectMapper.readTree(response.getContentAsString());
        assertThat(error.fieldNames()).toIterable()
            .containsExactlyInAnyOrder("code", "message", "traceId", "timestamp");
        assertThat(error.path("code").asText()).isEqualTo(expectedCode);
        assertThat(error.path("message").asText()).isNotBlank();
        assertThat(Instant.parse(error.path("timestamp").asText())).isNotNull();
        assertThat(response.getHeader(TRACE_HEADER)).isEqualTo(error.path("traceId").asText());
        return error;
    }
}
