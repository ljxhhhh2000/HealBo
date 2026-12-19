package com.healbo.booking;

import com.healbo.hospital.Doctor;
import com.healbo.hospital.DoctorRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/schedules")
public class ScheduleController {
    private final DoctorRepository doctors;
    private final DoctorScheduleRepository schedules;
    private final AppointmentService appointments;
    private final Clock clinicClock;

    public ScheduleController(
            DoctorRepository doctors,
            DoctorScheduleRepository schedules,
            AppointmentService appointments,
            Clock clinicClock
    ) {
        this.doctors = doctors;
        this.schedules = schedules;
        this.appointments = appointments;
        this.clinicClock = clinicClock;
    }

    @GetMapping("/calendar")
    public java.util.Map<String, String> calendar() {
        return java.util.Map.of("today", LocalDate.now(clinicClock).toString(),
            "timeZone", clinicClock.getZone().getId());
    }

    @GetMapping("/by-department")
    public List<ScheduleView> queryDepartmentSchedules(
            @RequestParam Long departmentId,
            @RequestParam LocalDate date
    ) {
        return appointments.queryBookableSchedules(departmentId, date.toString());
    }

    @GetMapping
    public List<ScheduleView> queryBookableSchedules(
            @RequestParam Long doctorId,
            @RequestParam LocalDate date
    ) {
        if (date.isBefore(LocalDate.now(clinicClock))) {
            return List.of();
        }
        Doctor doctor = doctors.findById(doctorId)
            .filter(Doctor::isActive)
            .orElseThrow(() -> new NoSuchElementException("Doctor not found"));
        LocalDateTime now = LocalDateTime.now(clinicClock);
        return schedules.findByWorkDateAndStatusOrderByStartTimeAsc(date, ScheduleStatus.OPEN)
            .stream()
            .filter(schedule -> schedule.getDoctorId().equals(doctor.getId()))
            .filter(schedule -> schedule.isBookable(now))
            .map(ScheduleView::from)
            .toList();
    }
}
