package com.healbo.booking;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDate;
import java.time.LocalTime;

public record ScheduleView(
        Long id,
        Long doctorId,
        LocalDate workDate,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm") LocalTime startTime,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm") LocalTime endTime,
        int capacity,
        int bookedCount,
        ScheduleStatus status
) {
    public static ScheduleView from(DoctorSchedule schedule) {
        return new ScheduleView(
            schedule.getId(),
            schedule.getDoctorId(),
            schedule.getWorkDate(),
            schedule.getStartTime(),
            schedule.getEndTime(),
            schedule.getCapacity(),
            schedule.getBookedCount(),
            schedule.getStatus()
        );
    }
}
