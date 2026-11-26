package com.healbo.booking;

import java.time.Instant;

public record AppointmentView(
    Long id,
    String appointmentNo,
    String patientId,
    Long scheduleId,
    ScheduleView schedule,
    AppointmentStatus status,
    Instant createdAt,
    Instant cancelledAt
) {
    public static AppointmentView from(Appointment appointment, DoctorSchedule schedule) {
        return new AppointmentView(
            appointment.getId(),
            appointment.getAppointmentNo(),
            appointment.getPatientId(),
            appointment.getScheduleId(),
            ScheduleView.from(schedule),
            appointment.getStatus(),
            appointment.getCreatedAt(),
            appointment.getCancelledAt()
        );
    }
}
