package com.healbo.hospital;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DepartmentController {
    private final DepartmentRepository departments;

    public DepartmentController(DepartmentRepository departments) {
        this.departments = departments;
    }

    public record DepartmentView(Long id, String name, String description, boolean active) {
        static DepartmentView from(Department department) {
            return new DepartmentView(
                department.getId(),
                department.getName(),
                department.getDescription(),
                department.isActive()
            );
        }
    }

    @GetMapping("/api/departments")
    public List<DepartmentView> listActiveDepartments() {
        return departments.findAllByActiveTrueOrderByNameAsc().stream()
            .map(DepartmentView::from)
            .toList();
    }
}
