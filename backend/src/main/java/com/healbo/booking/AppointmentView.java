package com.healbo.booking;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;

public record AppointmentView(
    Long id,
    String appointmentNo,
    String patientId,
    Long scheduleId,
    ScheduleView schedule,
    Instant startsAt,
    AppointmentStatus status,
    Instant createdAt,
    Instant cancelledAt
) {
    public static AppointmentView from(
            Appointment appointment,
            DoctorSchedule schedule,
            ZoneId clinicZone
    ) {
        return new AppointmentView(
            appointment.getId(),
            appointment.getAppointmentNo(),
            appointment.getPatientId(),
            appointment.getScheduleId(),
            appointment.scheduleView(schedule),
            startsAt(schedule, clinicZone),
            appointment.getStatus(),
            appointment.getCreatedAt(),
            appointment.getCancelledAt()
        );
    }

    private static Instant startsAt(DoctorSchedule schedule, ZoneId clinicZone) {
        Objects.requireNonNull(clinicZone, "clinicZone");
        return LocalDateTime.of(schedule.getWorkDate(), schedule.getStartTime())
            .atZone(clinicZone)
            .toInstant();
    }
}
