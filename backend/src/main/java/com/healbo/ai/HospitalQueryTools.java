package com.healbo.ai;

import com.healbo.hospital.DepartmentRepository;
import dev.langchain4j.agent.tool.Tool;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class HospitalQueryTools {
    private final DepartmentRepository departments;

    public HospitalQueryTools(DepartmentRepository departments) {
        this.departments = departments;
    }

    @Tool("查询当前可用的医院科室；不创建预约")
    public List<DepartmentSummary> listDepartments() {
        return departments.findAllByActiveTrueOrderByNameAsc().stream()
            .map(department -> new DepartmentSummary(
                department.getId(), department.getName(), department.getDescription()
            ))
            .toList();
    }

    public record DepartmentSummary(Long id, String name, String description) {}
}
