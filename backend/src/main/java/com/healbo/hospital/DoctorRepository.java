package com.healbo.hospital;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DoctorRepository extends JpaRepository<Doctor, Long> {
    @org.springframework.data.jpa.repository.Query(value = "select d.id from doctor d join department dep "
        + "on d.department_id = dep.id where d.id = :doctor and (dep.active = false or d.active = false) for update",
        nativeQuery = true)
    java.util.Optional<Long> findInactiveProvider(@org.springframework.data.repository.query.Param("doctor") Long doctor);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select d from Doctor d where d.id = :id")
    java.util.Optional<Doctor> lockForScheduling(@org.springframework.data.repository.query.Param("id") Long id);

    List<Doctor> findByDepartmentIdAndActiveTrue(Long departmentId);

    List<Doctor> findAllByActiveTrueOrderByNameAsc();
}
