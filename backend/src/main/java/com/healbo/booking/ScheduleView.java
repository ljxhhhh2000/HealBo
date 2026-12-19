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
        ScheduleStatus status,
        String doctorName, String doctorTitle, String departmentName
) {
    public ScheduleView(Long id, Long doctorId, LocalDate date, LocalTime start, LocalTime end,
            int capacity, int booked, ScheduleStatus status) {
        this(id, doctorId, date, start, end, capacity, booked, status, null, null, null);
    }

    ScheduleView withProvider(String name, String title, String department) {
        return new ScheduleView(id, doctorId, workDate, startTime, endTime, capacity, bookedCount,
            status, name, title, department);
    }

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
