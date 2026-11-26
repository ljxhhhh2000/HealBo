package com.healbo.booking;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AppointmentRepository extends JpaRepository<Appointment, Long> {
    List<Appointment> findByPatientIdOrderByCreatedAtDesc(String patientId);

    Optional<Appointment> findByIdAndPatientId(Long id, String patientId);

    Optional<Appointment> findByActiveBookingKey(String activeBookingKey);
}
