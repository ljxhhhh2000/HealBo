package com.healbo.booking;

import com.healbo.hospital.Department;
import com.healbo.hospital.Doctor;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DoctorScheduleRepository extends JpaRepository<DoctorSchedule, Long> {
    List<DoctorSchedule> findByWorkDateAndStatusOrderByStartTimeAsc(
        LocalDate workDate, ScheduleStatus status);

    List<DoctorSchedule> findByDoctorIdAndWorkDateOrderByStartTimeAsc(
        Long doctorId, LocalDate workDate);

    boolean existsByDoctorIdAndWorkDateAndStartTime(
        Long doctorId, LocalDate workDate, LocalTime startTime);

    @Query("select s from DoctorSchedule s, Doctor d, Department dep "
        + "where d.id = s.doctorId and d.departmentId = dep.id and dep.id = :departmentId "
        + "and d.active = true and dep.active = true "
        + "and s.workDate = :workDate and s.status = com.healbo.booking.ScheduleStatus.OPEN "
        + "order by s.startTime asc")
    List<DoctorSchedule> findOpenByDepartmentAndWorkDate(
        @Param("departmentId") Long departmentId, @Param("workDate") LocalDate workDate);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from DoctorSchedule s where s.id = :id")
    Optional<DoctorSchedule> lockById(@Param("id") Long id);
}
