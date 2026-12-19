package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healbo.common.ApiErrorCoded;
import com.healbo.common.HashUtils;
import com.healbo.common.JsonUtils;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.hospital.Doctor;
import com.healbo.hospital.DoctorRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

class AppointmentServiceTest {
    private static final Clock CLOCK = Clock.fixed(
        Instant.parse("2026-11-24T01:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private static final PreviewTokenPayload PREVIEW =
        new PreviewTokenPayload("p1", 1L, Instant.parse("2026-11-24T10:10:00Z"));

    private final PreviewTokenService tokens = mock(PreviewTokenService.class);
    private final DoctorScheduleRepository schedules = mock(DoctorScheduleRepository.class);
    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final BookingSafetyService safety = mock(BookingSafetyService.class);
    private final DoctorRepository doctors = mock(DoctorRepository.class);
    private final DepartmentRepository departments = mock(DepartmentRepository.class);
    private final AppointmentService service = new AppointmentService(
        tokens, schedules, appointments, idempotency, audit, safety, doctors, departments, CLOCK);

    @Test
    void rejectsFullScheduleWithoutWritingAppointment() {
        DoctorSchedule schedule = mock(DoctorSchedule.class);
        stubProcessingRecord();
        when(tokens.parse("token")).thenReturn(PREVIEW);
        when(schedules.lockById(1L)).thenReturn(Optional.of(schedule));
        when(schedule.isBookable(any())).thenReturn(false);

        assertThatThrownBy(() -> service.create("p1", "token", "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("号源")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
        verify(appointments, never()).save(any());
        verify(schedules, never()).saveAndFlush(any());
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectsTokenForAnotherPatientBeforeLockingSchedule() {
        stubProcessingRecord();
        when(tokens.parse("token")).thenReturn(
            new PreviewTokenPayload("other", 1L, PREVIEW.expiresAt()));

        assertThatThrownBy(() -> service.create("p1", "token", "key-1", "trace-1"))
            .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(schedules, appointments);
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectsNewHoldAfterSlotLockWithoutConsumingCapacity() {
        stubActiveProviders();
        DoctorSchedule schedule = schedule();
        stubProcessingRecord();
        when(tokens.parse("token")).thenReturn(PREVIEW);
        when(schedules.lockById(1L)).thenReturn(Optional.of(schedule));
        when(safety.blockedAtCommit("p1")).thenReturn(true);

        assertThatThrownBy(() -> service.create("p1", "token", "key-1", "trace-1"))
            .isInstanceOf(AppointmentService.EmergencyCareRequiredException.class);
        var order = org.mockito.Mockito.inOrder(safety, schedules);
        order.verify(safety).isEmergencyBlocked("p1");
        order.verify(schedules).lockById(1L);
        order.verify(safety).blockedAtCommit("p1");
        verify(appointments, never()).saveAndFlush(any());
        assertThat(schedule.getBookedCount()).isZero();
    }

    @Test
    void createsAppointmentAndCompletesIdempotencyAndAuditAtomically() {
        stubActiveProviders();
        DoctorSchedule schedule = schedule();
        IdempotencyRecord record = stubProcessingRecord();
        when(tokens.parse("token")).thenReturn(PREVIEW);
        when(schedules.lockById(1L)).thenReturn(Optional.of(schedule));
        when(appointments.findByActiveBookingKey("p1:1")).thenReturn(Optional.empty());
        doAnswer(invocation -> {
            Appointment appointment = invocation.getArgument(0);
            ReflectionTestUtils.setField(appointment, "id", 42L);
            ReflectionTestUtils.setField(appointment, "createdAt", Instant.parse("2026-11-24T01:00:00Z"));
            return appointment;
        }).when(appointments).saveAndFlush(any(Appointment.class));

        AppointmentView view = service.create("p1", "token", "key-1", "trace-1");

        assertThat(view.id()).isEqualTo(42L);
        assertThat(view.patientId()).isEqualTo("p1");
        assertThat(view.scheduleId()).isEqualTo(1L);
        assertThat(view.startsAt()).isEqualTo(Instant.parse("2026-11-25T02:00:00Z"));
        assertThat(view.status()).isEqualTo(AppointmentStatus.CONFIRMED);
        assertThat(view.appointmentNo())
            .matches("HB" + java.time.LocalDate.now(java.time.ZoneOffset.UTC)
                .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) + "[0-9A-F]{12}");
        assertThat(schedule.getBookedCount()).isEqualTo(1);
        assertThat(schedule.getStatus()).isEqualTo(ScheduleStatus.FULL);
        assertThat(record.getStatus()).isEqualTo("COMPLETED");
        assertThat(record.getAppointmentId()).isEqualTo(42L);
        assertThat(JsonUtils.read(record.getResponseJson(), AppointmentView.class)).isEqualTo(view);

        ArgumentCaptor<Appointment> savedAppointment = ArgumentCaptor.forClass(Appointment.class);
        verify(appointments).saveAndFlush(savedAppointment.capture());
        assertThat(savedAppointment.getValue().getActiveBookingKey()).isEqualTo("p1:1");
        verify(audit).successWithTrace(eq("trace-1"), eq("p1"), eq("APPOINTMENT_CREATE"), eq("APPOINTMENT"), eq("42"),
            any(AuditDetails.class));

        var order = inOrder(idempotency, safety, schedules, appointments, audit);
        order.verify(idempotency).findCompletedByUserIdAndIdempotencyKey("p1", "key-1");
        order.verify(safety).isEmergencyBlocked("p1");
        order.verify(idempotency).insertIfAbsent("p1", "key-1",
            HashUtils.sha256("CREATE:p1:token"));
        order.verify(idempotency).findByUserIdAndIdempotencyKey("p1", "key-1");
        order.verify(schedules).lockById(1L);
        order.verify(appointments).findByActiveBookingKey("p1:1");
        order.verify(appointments).saveAndFlush(any(Appointment.class));
        order.verify(schedules).saveAndFlush(schedule);
        order.verify(idempotency).save(record);
        order.verify(audit).successWithTrace(eq("trace-1"), eq("p1"), eq("APPOINTMENT_CREATE"), eq("APPOINTMENT"), eq("42"),
            any(AuditDetails.class));
    }

    @Test
    void replaysCompletedResponseWithoutRecheckingSafetyOrWritingAgain() {
        AppointmentView original = new AppointmentView(
            42L, "HB20261124ABCDEF123456", "p1", 1L, ScheduleView.from(schedule()),
            Instant.parse("2026-11-25T02:00:00Z"),
            AppointmentStatus.CONFIRMED, Instant.parse("2026-11-24T01:00:00Z"), null);
        IdempotencyRecord record = new IdempotencyRecord("p1", "key-1",
            HashUtils.sha256("CREATE:p1:token"));
        record.complete(42L, JsonUtils.write(original));
        when(idempotency.findCompletedByUserIdAndIdempotencyKey("p1", "key-1"))
            .thenReturn(Optional.of(record));

        AppointmentView replay = service.create("p1", "token", "key-1", "trace-2");

        assertThat(replay).isEqualTo(original);
        verify(idempotency).findCompletedByUserIdAndIdempotencyKey("p1", "key-1");
        verify(idempotency, never()).findByUserIdAndIdempotencyKey(any(), any());
        verify(idempotency, never()).insertIfAbsent(any(), any(), any());
        verifyNoInteractions(tokens, safety, schedules, appointments, audit);
        verify(idempotency, never()).save(any());
    }

    @Test
    void rejectsIdempotencyKeyReuseWithDifferentContent() {
        IdempotencyRecord record = new IdempotencyRecord("p1", "key-1", "a".repeat(64));
        record.complete(42L, "{}");
        when(idempotency.findCompletedByUserIdAndIdempotencyKey("p1", "key-1"))
            .thenReturn(Optional.of(record));

        assertThatThrownBy(() -> service.create("p1", "different-token", "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("幂等键内容不一致")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(tokens, safety, schedules, appointments);
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
    }

    @Test
    void blocksCreationWhenLatestTriageRequiresEmergencyCare() {
        stubProcessingRecord();
        when(safety.isEmergencyBlocked("p1")).thenReturn(true);

        assertThatThrownBy(() -> service.create("p1", "token", "key-1", "trace-1"))
            .isInstanceOf(AppointmentService.EmergencyCareRequiredException.class)
            .satisfies(error -> assertThat(((ApiErrorCoded) error).errorCode())
                .isEqualTo("EMERGENCY_CARE_REQUIRED"));
        verifyNoInteractions(tokens, schedules, appointments);
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
        verify(idempotency, never()).insertIfAbsent(any(), any(), any());
    }

    @Test
    void returnsNotFoundWhenTokenScheduleNoLongerExists() {
        stubProcessingRecord();
        when(tokens.parse("token")).thenReturn(PREVIEW);
        when(schedules.lockById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create("p1", "token", "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("排班不存在")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND));
        verify(appointments, never()).save(any());
    }

    @Test
    void rejectsActiveDuplicateWithoutWritingAnotherAppointment() {
        stubActiveProviders();
        DoctorSchedule schedule = schedule();
        stubProcessingRecord();
        when(tokens.parse("token")).thenReturn(PREVIEW);
        when(schedules.lockById(1L)).thenReturn(Optional.of(schedule));
        when(appointments.findByActiveBookingKey("p1:1"))
            .thenReturn(Optional.of(Appointment.confirmed("p1", schedule, "p1:1")));

        assertThatThrownBy(() -> service.create("p1", "token", "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("已存在有效预约")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
        verify(appointments, never()).save(any());
        assertThat(schedule.getBookedCount()).isZero();
    }

    @Test
    void mapsMalformedOrExpiredTokenToUnprocessableEntity() {
        stubProcessingRecord();
        when(tokens.parse("token")).thenThrow(new IllegalArgumentException("预览令牌已过期"));

        assertThatThrownBy(() -> service.create("p1", "token", "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("预览令牌")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
        verifyNoInteractions(schedules, appointments);
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
    }

    @Test
    void previewChecksEmergencyGateBeforeReadingSchedule() {
        when(safety.isEmergencyBlocked("p1")).thenReturn(true);

        assertThatThrownBy(() -> service.preview("p1", 1L))
            .isInstanceOf(AppointmentService.EmergencyCareRequiredException.class)
            .satisfies(error -> assertThat(((ApiErrorCoded) error).errorCode())
                .isEqualTo("EMERGENCY_CARE_REQUIRED"));
        verifyNoInteractions(schedules, tokens, appointments, idempotency, audit);
    }

    @Test
    void previewReturnsBoundTokenWithoutLockingOrReservingSchedule() {
        stubActiveProviders();
        DoctorSchedule schedule = schedule();
        when(schedules.findById(1L)).thenReturn(Optional.of(schedule));
        when(tokens.issue("p1", 1L)).thenReturn("signed-token");
        when(tokens.parse("signed-token")).thenReturn(PREVIEW);

        AppointmentPreview preview = service.preview("p1", 1L);

        assertThat(preview.scheduleId()).isEqualTo(1L);
        assertThat(preview.patientId()).isEqualTo("p1");
        assertThat(preview.previewToken()).isEqualTo("signed-token");
        assertThat(preview.expiresAt()).isEqualTo(PREVIEW.expiresAt());
        assertThat(preview.schedule().bookedCount()).isZero();
        assertThat(schedule.getBookedCount()).isZero();
        verify(schedules, never()).lockById(any());
        verify(schedules, never()).saveAndFlush(any());
        verifyNoInteractions(appointments, idempotency, audit);
    }

    @Test
    void previewRejectsMissingOrUnbookableScheduleWithoutIssuingToken() {
        when(schedules.findById(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.preview("p1", 1L))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND));

        DoctorSchedule full = schedule();
        full.incrementBookedCount();
        when(schedules.findById(1L)).thenReturn(Optional.of(full));
        assertThatThrownBy(() -> service.preview("p1", 1L))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("号源")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(tokens);
    }

    @Test
    void queriesOnlyCurrentlyBookableSchedulesInDepartment() {
        DoctorSchedule bookable = schedule();
        ReflectionTestUtils.setField(bookable, "workDate", LocalDate.of(2026, 11, 24));
        DoctorSchedule started = schedule();
        ReflectionTestUtils.setField(started, "workDate", LocalDate.of(2026, 11, 24));
        ReflectionTestUtils.setField(started, "startTime", LocalTime.of(8, 0));
        when(schedules.findOpenByDepartmentAndWorkDate(3L, LocalDate.of(2026, 11, 24)))
            .thenReturn(List.of(bookable, started));

        List<ScheduleView> result = service.queryBookableSchedules(3L, "2026-11-24");

        assertThat(result).extracting(ScheduleView::id).containsExactly(1L);
        assertThat(result.getFirst().bookedCount()).isZero();
    }

    @Test
    void queryReturnsEmptyForPastDateAndRejectsInvalidArguments() {
        assertThat(service.queryBookableSchedules(3L, "2026-11-23")).isEmpty();
        verifyNoInteractions(schedules);

        assertThatThrownBy(() -> service.queryBookableSchedules(0L, "2026-11-25"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.queryBookableSchedules(3L, "not-a-date"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void listsOnlyCurrentPatientsAppointmentsWithTheirSchedules() {
        DoctorSchedule firstSchedule = schedule();
        DoctorSchedule secondSchedule = schedule();
        ReflectionTestUtils.setField(secondSchedule, "id", 2L);
        Appointment first = Appointment.confirmed("p1", firstSchedule, "p1:1");
        Appointment second = Appointment.confirmed("p1", secondSchedule, "p1:2");
        ReflectionTestUtils.setField(first, "id", 41L);
        ReflectionTestUtils.setField(second, "id", 42L);
        when(appointments.findByPatientIdOrderByCreatedAtDesc("p1"))
            .thenReturn(List.of(second, first));
        when(schedules.findAllById(List.of(2L, 1L))).thenReturn(List.of(firstSchedule, secondSchedule));

        List<AppointmentView> result = service.list("p1");

        assertThat(result).extracting(AppointmentView::id).containsExactly(42L, 41L);
        assertThat(result).extracting(view -> view.schedule().id()).containsExactly(2L, 1L);
        assertThat(result).extracting(AppointmentView::startsAt)
            .containsExactly(Instant.parse("2026-11-25T02:00:00Z"), Instant.parse("2026-11-25T02:00:00Z"));
        verify(appointments).findByPatientIdOrderByCreatedAtDesc("p1");
        verify(appointments, never()).findAll();
    }

    @Test
    void detailUsesOwnershipScopedLookup() {
        DoctorSchedule schedule = schedule();
        Appointment appointment = Appointment.confirmed("p1", schedule, "p1:1");
        ReflectionTestUtils.setField(appointment, "id", 42L);
        when(appointments.findByIdAndPatientId(42L, "p1")).thenReturn(Optional.of(appointment));
        when(schedules.findById(1L)).thenReturn(Optional.of(schedule));

        AppointmentView view = service.get("p1", 42L);
        assertThat(view.id()).isEqualTo(42L);
        assertThat(view.startsAt()).isEqualTo(Instant.parse("2026-11-25T02:00:00Z"));

        when(appointments.findByIdAndPatientId(42L, "another-patient")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get("another-patient", 42L))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("不存在")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND));
        verify(appointments, never()).findById(any());
    }

    @Test
    void creationMethodIsTransactional() throws Exception {
        assertThat(AppointmentService.class.getMethod(
            "create", String.class, String.class, String.class, String.class)
            .isAnnotationPresent(Transactional.class)).isTrue();
    }

    private void stubActiveProviders() {
        Doctor doctor = new Doctor(3L, "合成医生", "主治医师", "内科");
        ReflectionTestUtils.setField(doctor, "id", 3L);
        Department department = new Department("内科", "内科门诊");
        ReflectionTestUtils.setField(department, "id", 3L);
        when(doctors.findById(3L)).thenReturn(Optional.of(doctor));
        when(departments.findByIdAndActiveTrue(3L)).thenReturn(Optional.of(department));
    }

    private IdempotencyRecord stubProcessingRecord() {
        IdempotencyRecord record = new IdempotencyRecord(
            "p1", "key-1", HashUtils.sha256("CREATE:p1:token"));
        when(idempotency.findByUserIdAndIdempotencyKey("p1", "key-1"))
            .thenReturn(Optional.of(record));
        return record;
    }

    private static DoctorSchedule schedule() {
        DoctorSchedule schedule = DoctorSchedule.open(
            3L, LocalDate.of(2026, 11, 25), LocalTime.of(10, 0), LocalTime.of(10, 30), 1);
        ReflectionTestUtils.setField(schedule, "id", 1L);
        return schedule;
    }
}
