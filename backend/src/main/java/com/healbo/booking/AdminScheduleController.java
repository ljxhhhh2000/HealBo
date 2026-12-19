package com.healbo.booking;

import com.healbo.common.ApiError;
import com.healbo.common.ApiErrorWriter;
import com.healbo.hospital.Doctor;
import com.healbo.hospital.DoctorRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/schedules")
public class AdminScheduleController {
    private static final String DUPLICATE_MESSAGE =
        "Schedule already exists for this doctor at the selected start time";

    private final DoctorRepository doctors;
    private final DoctorScheduleRepository schedules;
    private final ApiErrorWriter errorWriter;
    private final Clock clinicClock;
    private final AuditService audit;

    public AdminScheduleController(
            DoctorRepository doctors,
            DoctorScheduleRepository schedules,
            ApiErrorWriter errorWriter,
            Clock clinicClock,
            AuditService audit
    ) {
        this.doctors = doctors;
        this.schedules = schedules;
        this.errorWriter = errorWriter;
        this.clinicClock = clinicClock;
        this.audit = audit;
    }

    @PostMapping
    @Transactional
    public ResponseEntity<?> createSchedule(
            @Valid @RequestBody CreateScheduleRequest request,
            HttpServletRequest servletRequest
    ) {
        Doctor doctor = doctors.lockForScheduling(request.doctorId())
            .orElseThrow(() -> new NoSuchElementException("Doctor not found"));
        if (!doctor.isActive()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Doctor is not active");
        }
        if (doctors.findInactiveProvider(doctor.getId()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "医生或所属科室已停用");
        }
        if (request.workDate().isBefore(LocalDate.now(clinicClock))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Date must be today or later");
        }
        if (!request.endTime().isAfter(request.startTime())) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "endTime must be after startTime");
        }
        if (schedules.existsByDoctorIdAndWorkDateAndStartTime(
                doctor.getId(), request.workDate(), request.startTime())) {
            audit.currentFailure("SCHEDULE_CREATE", "SCHEDULE", String.valueOf(doctor.getId()),
                new AuditDetails(null, null, null, null, null, null, "DUPLICATE",
                    null, null, null, null));
            return duplicateResponse(servletRequest);
        }

        if (!request.workDate().atTime(request.startTime()).isAfter(java.time.LocalDateTime.now(clinicClock))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "排班开始时间已过，请重新选择");
        }
        boolean overlaps = schedules.findByDoctorIdAndWorkDateOrderByStartTimeAsc(doctor.getId(), request.workDate())
            .stream().anyMatch(slot -> slot.getStatus() != ScheduleStatus.CLOSED
                && request.startTime().isBefore(slot.getEndTime()) && slot.getStartTime().isBefore(request.endTime()));
        if (overlaps) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该医生已有重叠时段，请调整排班时间");
        }
        DoctorSchedule schedule = DoctorSchedule.open(
            doctor.getId(), request.workDate(), request.startTime(), request.endTime(),
            request.capacity());
        try {
            DoctorSchedule saved = schedules.save(schedule);
            audit.currentSuccess("SCHEDULE_CREATE", "SCHEDULE", String.valueOf(saved.getId()),
                new AuditDetails(null, null, null, null, null, null, "OPEN",
                    null, null, null, saved.getId()));
            return ResponseEntity.status(HttpStatus.CREATED).body(ScheduleView.from(saved));
        } catch (DataIntegrityViolationException exception) {
            if (!isDuplicate(exception)) {
                throw exception;
            }
            return duplicateResponse(servletRequest);
        }
    }

    @PostMapping("/{id}/close")
    @Transactional
    public ScheduleView closeSchedule(@PathVariable Long id) {
        try {
            DoctorSchedule schedule = schedules.lockById(id)
                .orElseThrow(() -> new NoSuchElementException("Schedule not found"));
            schedule.close();
            ScheduleView view = ScheduleView.from(schedule);
            audit.currentSuccess("SCHEDULE_CLOSE", "SCHEDULE", String.valueOf(id),
                new AuditDetails(null, null, null, null, null, null, "CLOSED",
                    null, null, null, id));
            return view;
        } catch (RuntimeException exception) {
            audit.currentFailure("SCHEDULE_CLOSE", "SCHEDULE", String.valueOf(id),
                new AuditDetails(null, null, null, null, null, null,
                    exception instanceof NoSuchElementException ? "NOT_FOUND" : "FAILURE",
                    null, null, null, id));
            throw exception;
        }
    }

    @GetMapping
    public List<ScheduleView> listSchedules(
            @RequestParam Long doctorId,
            @RequestParam LocalDate date
    ) {
        doctors.findById(doctorId)
            .orElseThrow(() -> new NoSuchElementException("Doctor not found"));
        return schedules.findByDoctorIdAndWorkDateOrderByStartTimeAsc(doctorId, date)
            .stream()
            .map(ScheduleView::from)
            .toList();
    }

    private ResponseEntity<?> duplicateResponse(HttpServletRequest request) {
        ApiError error = errorWriter.create(
            request, HttpStatus.CONFLICT, "DUPLICATE_RESOURCE", DUPLICATE_MESSAGE, null);
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .header(ApiErrorWriter.TRACE_HEADER, error.traceId())
            .body(error);
    }

    private boolean isDuplicate(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            String message = cause.getMessage();
            if (message != null
                    && (message.contains("uk_schedule_doctor_start")
                        || message.toLowerCase(Locale.ROOT).contains("duplicate entry"))) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}
