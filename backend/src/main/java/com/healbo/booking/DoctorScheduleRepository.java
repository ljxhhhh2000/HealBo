package com.healbo.booking;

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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from DoctorSchedule s where s.id = :id")
    Optional<DoctorSchedule> lockById(@Param("id") Long id);
}
