package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class HospitalQueryToolsTest {
    private final DepartmentRepository departments = mock(DepartmentRepository.class);
    private final HospitalQueryTools tools = new HospitalQueryTools(departments);

    @Test
    void listsOnlyTheActiveDepartmentsReturnedByTheRepository() {
        Department internal = department(1L, "内科", "内科门诊");
        Department surgery = department(2L, "外科", "外科门诊");
        when(departments.findAllByActiveTrueOrderByNameAsc()).thenReturn(List.of(internal, surgery));

        assertThat(tools.listDepartments()).containsExactly(
            new HospitalQueryTools.DepartmentSummary(1L, "内科", "内科门诊"),
            new HospitalQueryTools.DepartmentSummary(2L, "外科", "外科门诊")
        );
        verify(departments).findAllByActiveTrueOrderByNameAsc();
    }

    @Test
    void returnsEmptyWhenNoActiveDepartmentsExist() {
        when(departments.findAllByActiveTrueOrderByNameAsc()).thenReturn(List.of());

        assertThat(tools.listDepartments()).isEmpty();
    }

    private static Department department(Long id, String name, String description) {
        Department department = new Department(name, description);
        ReflectionTestUtils.setField(department, "id", id);
        return department;
    }
}
