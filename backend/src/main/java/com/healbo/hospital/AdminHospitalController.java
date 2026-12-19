package com.healbo.hospital;

import com.healbo.booking.AuditDetails;
import com.healbo.booking.AuditService;
import com.healbo.common.ApiError;
import com.healbo.common.ApiErrorWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin")
public class AdminHospitalController {
    private final DepartmentRepository departments;
    private final DoctorRepository doctors;
    private final ApiErrorWriter errorWriter;
    private final AuditService audit;

    public AdminHospitalController(
            DepartmentRepository departments,
            DoctorRepository doctors,
            ApiErrorWriter errorWriter,
            AuditService audit
    ) {
        this.departments = departments;
        this.doctors = doctors;
        this.errorWriter = errorWriter;
        this.audit = audit;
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

    @GetMapping("/departments")
    public List<DepartmentController.DepartmentView> listDepartments() {
        return departments.findAll().stream()
            .map(DepartmentController.DepartmentView::from).toList();
    }

    @GetMapping("/doctors")
    public List<DoctorController.DoctorView> listDoctors() {
        return doctors.findAll().stream().map(DoctorController.DoctorView::from).toList();
    }

    @PostMapping("/departments/{id}/activate")
    @org.springframework.transaction.annotation.Transactional
    public DepartmentController.DepartmentView activateDepartment(@PathVariable Long id) {
        Department department = departments.findById(id)
            .orElseThrow(() -> new NoSuchElementException("科室不存在"));
        department.activate();
        audit.currentSuccess("DEPARTMENT_ACTIVATE", "DEPARTMENT", id.toString(), AuditDetails.empty());
        return DepartmentController.DepartmentView.from(departments.save(department));
    }

    @PostMapping("/doctors/{id}/activate")
    @org.springframework.transaction.annotation.Transactional
    public DoctorController.DoctorView activateDoctor(@PathVariable Long id) {
        Doctor doctor = doctors.findById(id).orElseThrow(() -> new NoSuchElementException("医生不存在"));
        if (departments.findByIdAndActiveTrue(doctor.getDepartmentId()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请先启用医生所属科室");
        }
        doctor.activate();
        audit.currentSuccess("DOCTOR_ACTIVATE", "DOCTOR", id.toString(), AuditDetails.empty());
        return DoctorController.DoctorView.from(doctors.save(doctor));
    }

    @PostMapping("/departments/{id}/deactivate")
    public DepartmentController.DepartmentView deactivateDepartment(@PathVariable Long id) {
        try {
            Department department = departments.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Department not found"));
            department.deactivate();
            DepartmentController.DepartmentView view = DepartmentController.DepartmentView.from(
                departments.save(department));
            audit.currentSuccess("DEPARTMENT_DEACTIVATE", "DEPARTMENT", String.valueOf(id),
                AuditDetails.empty());
            return view;
        } catch (RuntimeException exception) {
            audit.currentFailure("DEPARTMENT_DEACTIVATE", "DEPARTMENT", String.valueOf(id),
                new AuditDetails(null, null, null, null, null, null,
                    exception instanceof NoSuchElementException ? "NOT_FOUND" : "FAILURE",
                    null, null, null, null));
            throw exception;
        }
    }

    @PostMapping("/doctors/{id}/deactivate")
    public DoctorController.DoctorView deactivateDoctor(@PathVariable Long id) {
        try {
            Doctor doctor = doctors.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Doctor not found"));
            doctor.deactivate();
            DoctorController.DoctorView view = DoctorController.DoctorView.from(doctors.save(doctor));
            audit.currentSuccess("DOCTOR_DEACTIVATE", "DOCTOR", String.valueOf(id), AuditDetails.empty());
            return view;
        } catch (RuntimeException exception) {
            audit.currentFailure("DOCTOR_DEACTIVATE", "DOCTOR", String.valueOf(id),
                new AuditDetails(null, null, null, null, null, null,
                    exception instanceof NoSuchElementException ? "NOT_FOUND" : "FAILURE",
                    null, null, null, null));
            throw exception;
        }
    }

    @PostMapping("/departments")
    public ResponseEntity<?> createDepartment(
            @Valid @RequestBody CreateDepartmentRequest request,
            HttpServletRequest servletRequest
    ) {
        Department department = new Department(request.name(), request.description());
        try {
            Department saved = departments.save(department);
            audit.currentSuccess("DEPARTMENT_CREATE", "DEPARTMENT", String.valueOf(saved.getId()),
                AuditDetails.empty());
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
        if (!department.isActive()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Department is not active");
        }
        Doctor doctor = new Doctor(
            department.getId(), request.name(), request.title(), request.specialty());
        try {
            Doctor saved = doctors.save(doctor);
            audit.currentSuccess("DOCTOR_CREATE", "DOCTOR", String.valueOf(saved.getId()),
                AuditDetails.empty());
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
