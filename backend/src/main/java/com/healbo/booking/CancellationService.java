package com.healbo.booking;

import com.healbo.common.HashUtils;
import com.healbo.common.JsonUtils;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CancellationService {
    private final AppointmentRepository appointmentRepository;
    private final DoctorScheduleRepository doctorScheduleRepository;
    private final IdempotencyRepository idempotencyRepository;
    private final AuditService audit;
    private final Clock clock;

    public CancellationService(
            AppointmentRepository appointmentRepository,
            DoctorScheduleRepository doctorScheduleRepository,
            IdempotencyRepository idempotencyRepository,
            AuditService audit,
            Clock clock
    ) {
        this.appointmentRepository = Objects.requireNonNull(appointmentRepository, "appointmentRepository");
        this.doctorScheduleRepository = Objects.requireNonNull(
            doctorScheduleRepository, "doctorScheduleRepository");
        this.idempotencyRepository = Objects.requireNonNull(idempotencyRepository, "idempotencyRepository");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public AppointmentView cancel(
            String patientId,
            Long appointmentId,
            String idempotencyKey,
            String traceId
    ) {
        try {
            return cancelBooked(patientId, appointmentId, idempotencyKey, traceId);
        } catch (RuntimeException exception) {
            audit.failureAfterRollbackWithTrace(traceId, patientId, "APPOINTMENT_CANCEL", "APPOINTMENT",
                String.valueOf(appointmentId),
                new AuditDetails(null, null, null, null, null, null,
                    failureCode(exception), null, null, null, null));
            throw exception;
        }
    }

    private AppointmentView cancelBooked(
            String patientId,
            Long appointmentId,
            String idempotencyKey,
            String traceId
    ) {
        String requestHash = HashUtils.sha256(patientId + ":" + appointmentId);
        idempotencyRepository.insertIfAbsent(patientId, idempotencyKey, requestHash);
        IdempotencyRecord record = idempotencyRepository
            .findByUserIdAndIdempotencyKey(patientId, idempotencyKey)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "幂等请求记录暂时不可用"));

        if (!record.getRequestHash().equals(requestHash)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "幂等键内容不一致");
        }
        if ("COMPLETED".equals(record.getStatus())) {
            return JsonUtils.read(record.getResponseJson(), AppointmentView.class);
        }
        if (!"PROCESSING".equals(record.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "幂等请求状态无效");
        }

        Appointment appointment = appointmentRepository
            .lockByIdAndPatientId(appointmentId, patientId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "预约不存在"));

        if (appointment.getStatus() == AppointmentStatus.CANCELLED) {
            DoctorSchedule currentSchedule = doctorScheduleRepository
                .findById(appointment.getScheduleId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "排班不存在"));
            AppointmentView currentView = AppointmentView.from(appointment, currentSchedule, clock.getZone());
            completeAndAudit(record, appointment, currentView, traceId);
            return currentView;
        }
        if (appointment.getStatus() != AppointmentStatus.CONFIRMED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "当前预约状态不可取消");
        }

        DoctorSchedule schedule = doctorScheduleRepository.lockById(appointment.getScheduleId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "排班不存在"));
        LocalDateTime startsAt = LocalDateTime.of(schedule.getWorkDate(), schedule.getStartTime());
        if (!LocalDateTime.now(clock).isBefore(startsAt)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "已到预约开始时间，不能取消");
        }

        appointment.cancel(Instant.now(clock));
        appointmentRepository.saveAndFlush(appointment);
        schedule.decrementBookedCount();
        doctorScheduleRepository.saveAndFlush(schedule);

        AppointmentView view = AppointmentView.from(appointment, schedule, clock.getZone());
        completeAndAudit(record, appointment, view, traceId);
        return view;
    }

    private void completeAndAudit(
            IdempotencyRecord record,
            Appointment appointment,
            AppointmentView view,
            String traceId
    ) {
        record.complete(appointment.getId(), JsonUtils.write(view));
        idempotencyRepository.save(record);
        audit.successWithTrace(traceId, appointment.getPatientId(), "APPOINTMENT_CANCEL", "APPOINTMENT",
            appointment.getId().toString(),
            new AuditDetails(null, null, null, null, null, null,
                "CANCELLED", null, null, null, appointment.getScheduleId()));
    }

    private static String failureCode(RuntimeException exception) {
        if (exception instanceof ResponseStatusException status
                && status.getStatusCode().is4xxClientError()) {
            return "HTTP_" + status.getStatusCode().value();
        }
        return exception.getClass().getSimpleName().toUpperCase(java.util.Locale.ROOT);
    }
}
