package com.healbo.hospital;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.healbo.booking.AuditDetails;
import com.healbo.booking.AuditService;
import com.healbo.common.ApiErrorWriter;
import com.healbo.config.SecurityConfig;
import com.healbo.identity.CustomUserDetailsService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AdminHospitalController.class)
@Import({SecurityConfig.class, ApiErrorWriter.class})
class AdminHospitalControllerTest {
    @Autowired private MockMvc mvc;
    @MockitoBean private DepartmentRepository departments;
    @MockitoBean private DoctorRepository doctors;
    @MockitoBean private CustomUserDetailsService userDetailsService;
    @MockitoBean private AuditService audit;

    private Department department;
    private Doctor doctor;

    @BeforeEach
    void setUp() {
        department = new Department("内科", "内科门诊");
        ReflectionTestUtils.setField(department, "id", 3L);
        doctor = new Doctor(3L, "合成医生", "主治医师", "内科");
        ReflectionTestUtils.setField(doctor, "id", 7L);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminListsActiveAndInactiveProviders() throws Exception {
        department.deactivate();
        doctor.deactivate();
        when(departments.findAll()).thenReturn(List.of(department));
        when(doctors.findAll()).thenReturn(List.of(doctor));

        mvc.perform(get("/api/admin/departments"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].active").value(false));
        mvc.perform(get("/api/admin/doctors"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].active").value(false));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminDeactivatesDepartmentAndDoctorWithoutDeletingThem() throws Exception {
        when(departments.findById(3L)).thenReturn(Optional.of(department));
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor));
        when(departments.save(department)).thenReturn(department);
        when(doctors.save(doctor)).thenReturn(doctor);

        mvc.perform(post("/api/admin/departments/3/deactivate").with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.active").value(false));
        mvc.perform(post("/api/admin/doctors/7/deactivate").with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.active").value(false));

        assertThat(department.isActive()).isFalse();
        assertThat(doctor.isActive()).isFalse();
        verify(departments).save(department);
        verify(doctors).save(doctor);
        verify(audit).currentSuccess(org.mockito.ArgumentMatchers.eq("DEPARTMENT_DEACTIVATE"),
            org.mockito.ArgumentMatchers.eq("DEPARTMENT"), org.mockito.ArgumentMatchers.eq("3"),
            any(AuditDetails.class));
        verify(audit).currentSuccess(org.mockito.ArgumentMatchers.eq("DOCTOR_DEACTIVATE"),
            org.mockito.ArgumentMatchers.eq("DOCTOR"), org.mockito.ArgumentMatchers.eq("7"),
            any(AuditDetails.class));
        verify(departments, never()).delete(any());
        verify(doctors, never()).delete(any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void deactivatingMissingProviderReturnsNotFound() throws Exception {
        when(departments.findById(404L)).thenReturn(Optional.empty());
        when(doctors.findById(404L)).thenReturn(Optional.empty());

        mvc.perform(post("/api/admin/departments/404/deactivate").with(csrf()))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/admin/doctors/404/deactivate").with(csrf()))
            .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotDeactivateProvidersOrReadAdminLists() throws Exception {
        mvc.perform(post("/api/admin/departments/3/deactivate").with(csrf()))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/doctors/7/deactivate").with(csrf()))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/departments")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/doctors")).andExpect(status().isForbidden());

        verifyNoInteractions(departments, doctors);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void creatingDoctorInInactiveDepartmentIsRejected() throws Exception {
        department.deactivate();
        when(departments.findById(3L)).thenReturn(Optional.of(department));

        mvc.perform(post("/api/admin/doctors").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"departmentId\":3,\"name\":\"新医生\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("Department is not active"));

        verify(doctors, never()).save(any());
    }
}
