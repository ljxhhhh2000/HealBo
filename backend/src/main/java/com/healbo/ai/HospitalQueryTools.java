package com.healbo.ai;

import com.healbo.booking.AuditDetails;
import com.healbo.booking.AuditService;
import com.healbo.hospital.DepartmentRepository;
import dev.langchain4j.agent.tool.Tool;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class HospitalQueryTools {
    private final DepartmentRepository departments;
    private final AuditService audit;

    public HospitalQueryTools(DepartmentRepository departments, AuditService audit) {
        this.departments = departments;
        this.audit = audit;
    }

    @Tool("查询当前可用的医院科室；不创建预约")
    public List<DepartmentSummary> listDepartments() {
        try {
            List<DepartmentSummary> result = departments.findAllByActiveTrueOrderByNameAsc().stream()
                .map(department -> new DepartmentSummary(
                    department.getId(), department.getName(), department.getDescription()
                ))
                .toList();
            audit.currentSuccess("TOOL_CALL", "HOSPITAL_QUERY", "departments",
                new AuditDetails(null, null, null, null, null, "listDepartments",
                    "SUCCESS", result.size(), null, null, null));
            return result;
        } catch (RuntimeException exception) {
            audit.currentFailure("TOOL_CALL", "HOSPITAL_QUERY", "departments",
                new AuditDetails(null, null, null, null, null, "listDepartments",
                    "FAILURE", null, null, null, null));
            throw exception;
        }
    }

    public record DepartmentSummary(Long id, String name, String description) {}
}
