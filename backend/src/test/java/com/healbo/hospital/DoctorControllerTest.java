package com.healbo.hospital;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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
import java.util.Optional;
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
class DoctorControllerTest {
    private static final String TRACE_HEADER = ApiErrorWriter.TRACE_HEADER;
    private static final String TRACE_VALUE = "doctor-duplicate-trace";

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
    void anonymousDoctorListIsUnauthorized() throws Exception {
        mvc.perform(get("/api/doctors"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void authenticatedDoctorListReturnsActiveDoctorViews() throws Exception {
        Doctor doctor = doctor(7L, 3L, "测试医生", "主治医师", "内科");
        when(doctors.findAllByActiveTrueOrderByNameAsc()).thenReturn(List.of(doctor));

        mvc.perform(get("/api/doctors"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(7))
            .andExpect(jsonPath("$[0].departmentId").value(3))
            .andExpect(jsonPath("$[0].name").value("测试医生"))
            .andExpect(jsonPath("$[0].title").value("主治医师"))
            .andExpect(jsonPath("$[0].specialty").value("内科"))
            .andExpect(jsonPath("$[0].active").value(true))
            .andExpect(jsonPath("$[0].createdAt").doesNotExist())
            .andExpect(jsonPath("$[0].updatedAt").doesNotExist());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCreatesDoctorAndReturnsCreatedView() throws Exception {
        Department department = new Department("内科", "内科门诊");
        ReflectionTestUtils.setField(department, "id", 3L);
        when(departments.findById(3L)).thenReturn(Optional.of(department));
        when(doctors.save(any(Doctor.class))).thenAnswer(invocation -> {
            Doctor doctor = invocation.getArgument(0);
            ReflectionTestUtils.setField(doctor, "id", 9L);
            return doctor;
        });

        mvc.perform(post("/api/admin/doctors")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"departmentId\":3,\"name\":\"测试医生\","
                    + "\"title\":\"主治医师\",\"specialty\":\"内科\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(9))
            .andExpect(jsonPath("$.departmentId").value(3))
            .andExpect(jsonPath("$.name").value("测试医生"))
            .andExpect(jsonPath("$.title").value("主治医师"))
            .andExpect(jsonPath("$.specialty").value("内科"))
            .andExpect(jsonPath("$.active").value(true));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotCreateDoctor() throws Exception {
        mvc.perform(post("/api/admin/doctors")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"departmentId\":3,\"name\":\"测试医生\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void missingDoctorDepartmentReturnsStableNotFoundErrorWithoutSavingDoctor() throws Exception {
        when(departments.findById(404L)).thenReturn(Optional.empty());

        MvcResult result = mvc.perform(post("/api/admin/doctors")
                .with(csrf())
                .header(TRACE_HEADER, "doctor-missing-department-trace")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"departmentId\":404,\"name\":\"测试医生\"}"))
            .andExpect(status().isNotFound())
            .andReturn();

        JsonNode error = assertApiError(result, 404, "NOT_FOUND");
        assertThat(error.path("message").asText()).isEqualTo("Department not found");
        assertThat(error.path("traceId").asText()).isEqualTo("doctor-missing-department-trace");
        verify(doctors, never()).save(any(Doctor.class));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void duplicateDoctorNameInDepartmentReturnsStableConflictError() throws Exception {
        Department department = new Department("内科", "内科门诊");
        ReflectionTestUtils.setField(department, "id", 3L);
        when(departments.findById(3L)).thenReturn(Optional.of(department));
        when(doctors.save(any(Doctor.class)))
            .thenThrow(new DataIntegrityViolationException("uk_doctor_department_name"));

        MvcResult result = mvc.perform(post("/api/admin/doctors")
                .with(csrf())
                .header(TRACE_HEADER, TRACE_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"departmentId\":3,\"name\":\"测试医生\"}"))
            .andExpect(status().isConflict())
            .andReturn();

        JsonNode error = assertApiError(result, 409, "DUPLICATE_RESOURCE");
        assertThat(error.path("message").asText())
            .isEqualTo("Doctor name already exists in this department");
        assertThat(error.path("traceId").asText()).isEqualTo(TRACE_VALUE);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void missingDoctorDepartmentIdIsRejectedByValidation() throws Exception {
        mvc.perform(post("/api/admin/doctors")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"测试医生\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.fieldErrors.departmentId").isNotEmpty());
    }

    private Doctor doctor(
            Long id,
            Long departmentId,
            String name,
            String title,
            String specialty
    ) {
        Doctor doctor = new Doctor(departmentId, name, title, specialty);
        ReflectionTestUtils.setField(doctor, "id", id);
        return doctor;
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
