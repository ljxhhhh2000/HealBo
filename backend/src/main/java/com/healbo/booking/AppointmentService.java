package com.healbo.booking;

import com.healbo.common.ApiErrorCoded;
import com.healbo.common.JsonUtils;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.hospital.DoctorRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AppointmentService {
    private final PreviewTokenService previewTokenService;
    private final DoctorScheduleRepository doctorScheduleRepository;
    private final AppointmentRepository appointmentRepository;
    private final IdempotencyRepository idempotencyRepository;
    private final AuditService audit;
    private final BookingSafetyService bookingSafetyService;
    private final DoctorRepository doctors;
    private final DepartmentRepository departments;
    private final Clock clock;

    public AppointmentService(
            PreviewTokenService previewTokenService,
            DoctorScheduleRepository doctorScheduleRepository,
            AppointmentRepository appointmentRepository,
            IdempotencyRepository idempotencyRepository,
            AuditService audit,
            BookingSafetyService bookingSafetyService,
            DoctorRepository doctors,
            DepartmentRepository departments,
            Clock clock
    ) {
        this.previewTokenService = previewTokenService;
        this.doctorScheduleRepository = doctorScheduleRepository;
        this.appointmentRepository = appointmentRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.audit = audit;
        this.bookingSafetyService = bookingSafetyService;
        this.doctors = doctors;
        this.departments = departments;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public AppointmentView create(
            String patientId,
            String previewToken,
            String idempotencyKey,
            String traceId
    ) {
        try {
            return createBooked(patientId, previewToken, idempotencyKey, traceId);
        } catch (RuntimeException exception) {
            audit.failureAfterRollbackWithTrace(traceId, patientId, "APPOINTMENT_CREATE", "APPOINTMENT", "pending",
                AuditDetails.failure(exception));
            throw exception;
        }
    }

    private AppointmentView createBooked(
            String patientId,
            String previewToken,
            String idempotencyKey,
            String traceId
    ) {
        var claim = new BookingClaim("CREATE", patientId, previewToken);
        String requestHash = claim.hash();
        IdempotencyRecord completed = idempotencyRepository
            .findCompletedByUserIdAndIdempotencyKey(patientId, idempotencyKey)
            .orElse(null);
        if (completed != null) return claim.replay(completed);
        if (bookingSafetyService.isEmergencyBlocked(patientId)) {
            throw new EmergencyCareRequiredException();
        }

        idempotencyRepository.insertIfAbsent(patientId, idempotencyKey, requestHash);
        IdempotencyRecord record = idempotencyRepository
            .findByUserIdAndIdempotencyKey(patientId, idempotencyKey)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "幂等请求记录暂时不可用"));

        var replay = claim.replay(record);
        if (replay != null) return replay;

        PreviewTokenPayload preview;
        try {
            preview = previewTokenService.parse(previewToken);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_ENTITY, "预览令牌无效或已过期", exception);
        }
        if (!preview.patientId().equals(patientId)) {
            throw new AccessDeniedException("预览令牌不属于当前患者");
        }

        DoctorSchedule schedule = doctorScheduleRepository.lockById(preview.scheduleId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "排班不存在"));

        if (!schedule.isBookable(LocalDateTime.now(clock))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "号源已满或排班不可预约");
        }
        var provider = activeProvider(schedule);

        String activeKey = patientId + ":" + schedule.getId();
        if (appointmentRepository.findByActiveBookingKey(activeKey).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已存在有效预约");
        }

        // Lock after waiting for the slot. Under InnoDB REPEATABLE READ the
        // unique patient key (or the insertion gap) stays locked until commit.
        if (bookingSafetyService.blockedAtCommit(patientId)) {
            throw new EmergencyCareRequiredException();
        }
        Appointment appointment = Appointment.confirmed(patientId, schedule, activeKey);
        appointment.rememberProvider(provider);
        appointmentRepository.saveAndFlush(appointment);
        schedule.incrementBookedCount();
        doctorScheduleRepository.saveAndFlush(schedule);

        AppointmentView view = AppointmentView.from(appointment, schedule, clock.getZone());
        record.complete(appointment.getId(), JsonUtils.write(view));
        idempotencyRepository.save(record);
        audit.successWithTrace(traceId, patientId, "APPOINTMENT_CREATE", "APPOINTMENT",
            appointment.getId().toString(),
            AuditDetails.schedule("CONFIRMED", schedule.getId()));
        return view;
    }

    @Transactional(readOnly = true)
    public List<AppointmentView> list(String patientId) {
        List<Appointment> patientAppointments =
            appointmentRepository.findByPatientIdOrderByCreatedAtDesc(patientId);
        List<Long> scheduleIds = patientAppointments.stream()
            .map(Appointment::getScheduleId).distinct().toList();
        Map<Long, DoctorSchedule> schedulesById = doctorScheduleRepository.findAllById(scheduleIds)
            .stream().collect(Collectors.toMap(DoctorSchedule::getId, schedule -> schedule));
        return patientAppointments.stream().map(appointment -> {
            DoctorSchedule schedule = schedulesById.get(appointment.getScheduleId());
            if (schedule == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "排班不存在");
            }
            return AppointmentView.from(appointment, schedule, clock.getZone());
        }).toList();
    }

    @Transactional(readOnly = true)
    public AppointmentView get(String patientId, Long appointmentId) {
        Appointment appointment = appointmentRepository
            .findByIdAndPatientId(appointmentId, patientId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "预约不存在"));
        DoctorSchedule schedule = doctorScheduleRepository.findById(appointment.getScheduleId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "排班不存在"));
        return AppointmentView.from(appointment, schedule, clock.getZone());
    }

    public AppointmentPreview preview(String patientId, Long scheduleId) {
        if (bookingSafetyService.isEmergencyBlocked(patientId)) {
            throw new EmergencyCareRequiredException();
        }
        DoctorSchedule schedule = doctorScheduleRepository.findById(scheduleId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "排班不存在"));
        if (!schedule.isBookable(LocalDateTime.now(clock))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "号源已满或排班不可预约");
        }
        var provider = activeProvider(schedule);

        String token = previewTokenService.issue(patientId, schedule.getId());
        PreviewTokenPayload payload = previewTokenService.parse(token);
        return new AppointmentPreview(
            schedule.getId(), provider, patientId, token, payload.expiresAt());
    }

    public List<ScheduleView> queryBookableSchedules(Long departmentId, String date) {
        if (departmentId == null || departmentId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "科室 ID 必须为正数");
        }
        LocalDate workDate;
        try {
            workDate = LocalDate.parse(date, DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException | NullPointerException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "日期格式无效", exception);
        }
        if (workDate.isBefore(LocalDate.now(clock))) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        return doctorScheduleRepository
            .findOpenByDepartmentAndWorkDate(departmentId, workDate)
            .stream()
            .filter(schedule -> schedule.isBookable(now))
            .map(ScheduleView::from)
            .toList();
    }


    private ScheduleView activeProvider(DoctorSchedule schedule) {
        var doctor = doctors.findById(schedule.getDoctorId()).filter(provider -> provider.isActive());
        var department = doctor.flatMap(provider -> departments.findByIdAndActiveTrue(provider.getDepartmentId()));
        if (doctor.isEmpty() || department.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "医生或科室已停用，无法预约");
        }
        return ScheduleView.from(schedule).withProvider(doctor.get().getName(), doctor.get().getTitle(),
            department.get().getName());
    }

    public static class EmergencyCareRequiredException extends ResponseStatusException
            implements ApiErrorCoded {
        public EmergencyCareRequiredException() {
            super(HttpStatus.CONFLICT, "请先线下急诊就医");
        }

        @Override
        public String errorCode() {
            return "EMERGENCY_CARE_REQUIRED";
        }
    }
}
