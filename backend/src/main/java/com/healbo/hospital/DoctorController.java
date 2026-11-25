package com.healbo.hospital;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DoctorController {
    private final DoctorRepository doctors;

    public DoctorController(DoctorRepository doctors) {
        this.doctors = doctors;
    }

    public record DoctorView(
            Long id,
            Long departmentId,
            String name,
            String title,
            String specialty,
            boolean active
    ) {
        static DoctorView from(Doctor doctor) {
            return new DoctorView(
                doctor.getId(),
                doctor.getDepartmentId(),
                doctor.getName(),
                doctor.getTitle(),
                doctor.getSpecialty(),
                doctor.isActive()
            );
        }
    }

    @GetMapping("/api/doctors")
    public List<DoctorView> listActiveDoctors() {
        return doctors.findAllByActiveTrueOrderByNameAsc().stream()
            .map(DoctorView::from)
            .toList();
    }
}
