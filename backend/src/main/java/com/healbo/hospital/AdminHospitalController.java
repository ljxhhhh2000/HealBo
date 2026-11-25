package com.healbo.hospital;

import com.healbo.common.ApiError;
import com.healbo.common.ApiErrorWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.NoSuchElementException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
public class AdminHospitalController {
    private final DepartmentRepository departments;
    private final DoctorRepository doctors;
    private final ApiErrorWriter errorWriter;

    public AdminHospitalController(
            DepartmentRepository departments,
            DoctorRepository doctors,
            ApiErrorWriter errorWriter
    ) {
        this.departments = departments;
        this.doctors = doctors;
        this.errorWriter = errorWriter;
    }

    public record CreateDepartmentRequest(
        @NotBlank String name,
        @Size(max = 500) String description
    ) {}

    public record CreateDoctorRequest(
        @NotNull Long departmentId,
        @NotBlank String name,
        @Size(max = 100) String title,
        @Size(max = 255) String specialty
    ) {}

    @PostMapping("/departments")
    public ResponseEntity<?> createDepartment(
            @Valid @RequestBody CreateDepartmentRequest request,
            HttpServletRequest servletRequest
    ) {
        Department department = new Department(request.name(), request.description());
        try {
            Department saved = departments.save(department);
            return ResponseEntity.status(HttpStatus.CREATED)
                .body(DepartmentController.DepartmentView.from(saved));
        } catch (DataIntegrityViolationException exception) {
            if (!isDuplicateName(exception, "uk_department_name")) {
                throw exception;
            }
            return duplicateResponse(servletRequest, "Department name already exists");
        }
    }

    @PostMapping("/doctors")
    public ResponseEntity<?> createDoctor(
            @Valid @RequestBody CreateDoctorRequest request,
            HttpServletRequest servletRequest
    ) {
        Department department = departments.findById(request.departmentId())
            .orElseThrow(() -> new NoSuchElementException("Department not found"));
        Doctor doctor = new Doctor(
            department.getId(), request.name(), request.title(), request.specialty());
        try {
            Doctor saved = doctors.save(doctor);
            return ResponseEntity.status(HttpStatus.CREATED)
                .body(DoctorController.DoctorView.from(saved));
        } catch (DataIntegrityViolationException exception) {
            if (!isDuplicateName(exception, "uk_doctor_department_name")) {
                throw exception;
            }
            return duplicateResponse(servletRequest,
                "Doctor name already exists in this department");
        }
    }

    private ResponseEntity<?> duplicateResponse(HttpServletRequest request, String message) {
        ApiError error = errorWriter.create(
            request, HttpStatus.CONFLICT, "DUPLICATE_RESOURCE", message, null);
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .header(ApiErrorWriter.TRACE_HEADER, error.traceId())
            .body(error);
    }

    private boolean isDuplicateName(DataIntegrityViolationException exception, String constraint) {
        Throwable cause = exception;
        while (cause != null) {
            String message = cause.getMessage();
            if (message != null
                    && (message.contains(constraint)
                        || message.toLowerCase(java.util.Locale.ROOT).contains("duplicate entry"))) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}
