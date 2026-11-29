package com.healbo.booking;

import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppointmentRepository extends JpaRepository<Appointment, Long> {
    List<Appointment> findByPatientIdOrderByCreatedAtDesc(String patientId);

    Optional<Appointment> findByIdAndPatientId(Long id, String patientId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Appointment a where a.id = :id and a.patientId = :patientId")
    Optional<Appointment> lockByIdAndPatientId(
        @Param("id") Long id, @Param("patientId") String patientId);

    Optional<Appointment> findByActiveBookingKey(String activeBookingKey);
}
