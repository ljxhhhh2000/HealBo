package com.healbo.hospital;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DoctorRepository extends JpaRepository<Doctor, Long> {
    List<Doctor> findByDepartmentIdAndActiveTrue(Long departmentId);

    List<Doctor> findAllByActiveTrueOrderByNameAsc();
}
