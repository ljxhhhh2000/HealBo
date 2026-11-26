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

import com.healbo.common.HashUtils;
import com.healbo.common.JsonUtils;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

class CancellationIdempotencyTest {
    private static final Clock CLOCK = Clock.fixed(
        Instant.parse("2026-11-24T01:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private static final String REQUEST_HASH =
        "54bf11602497e1930f7def4102568e23f385c67c339f5fc0736a1dd28ad6b4df";

    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final DoctorScheduleRepository schedules = mock(DoctorScheduleRepository.class);
    private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final CancellationService service = new CancellationService(
        appointments, schedules, idempotency, audit, CLOCK);

    @Test
    void cancelsAndReleasesCapacityOnceWithIdempotencyAndAudit() {
        DoctorSchedule schedule = schedule();
        schedule.incrementBookedCount();
        Appointment appointment = appointment(schedule);
        IdempotencyRecord record = processingRecord(REQUEST_HASH);
        when(appointments.lockByIdAndPatientId(42L, "p1")).thenReturn(Optional.of(appointment));
        when(schedules.lockById(1L)).thenReturn(Optional.of(schedule));
        doAnswer(invocation -> invocation.getArgument(0)).when(appointments).saveAndFlush(any());
        doAnswer(invocation -> invocation.getArgument(0)).when(schedules).saveAndFlush(any());

        AppointmentView view = service.cancel("p1", 42L, "key-1", "trace-1");

        assertThat(view.id()).isEqualTo(42L);
        assertThat(view.startsAt()).isEqualTo(Instant.parse("2026-11-25T02:00:00Z"));
        assertThat(view.status()).isEqualTo(AppointmentStatus.CANCELLED);
        assertThat(view.cancelledAt()).isEqualTo(CLOCK.instant());
        assertThat(appointment.getActiveBookingKey()).isNull();
        assertThat(appointment.getCancelledAt()).isEqualTo(CLOCK.instant());
        assertThat(schedule.getBookedCount()).isZero();
        assertThat(schedule.getStatus()).isEqualTo(ScheduleStatus.OPEN);
        assertThat(record.getStatus()).isEqualTo("COMPLETED");
        assertThat(record.getAppointmentId()).isEqualTo(42L);
        assertThat(JsonUtils.read(record.getResponseJson(), AppointmentView.class)).isEqualTo(view);

        verify(audit).successWithTrace(eq("trace-1"), eq("p1"), eq("APPOINTMENT_CANCEL"), eq("APPOINTMENT"), eq("42"),
            any(AuditDetails.class));

        var order = inOrder(idempotency, appointments, schedules, audit);
        order.verify(idempotency).insertIfAbsent("p1", "key-1", REQUEST_HASH);
        order.verify(appointments).lockByIdAndPatientId(42L, "p1");
        order.verify(schedules).lockById(1L);
        order.verify(appointments).saveAndFlush(appointment);
        order.verify(schedules).saveAndFlush(schedule);
        order.verify(idempotency).save(record);
        order.verify(audit).successWithTrace(eq("trace-1"), eq("p1"), eq("APPOINTMENT_CANCEL"), eq("APPOINTMENT"), eq("42"),
            any(AuditDetails.class));
    }

    @Test
    void replaysCompletedCancellationWithoutReleasingCapacityAgain() {
        DoctorSchedule schedule = schedule();
        Appointment cancelled = appointment(schedule);
        cancelled.cancel(CLOCK.instant());
        AppointmentView original = AppointmentView.from(cancelled, schedule, CLOCK.getZone());
        IdempotencyRecord record = new IdempotencyRecord("p1", "key-1", REQUEST_HASH);
        record.complete(42L, JsonUtils.write(original));
        when(idempotency.findByUserIdAndIdempotencyKey("p1", "key-1"))
            .thenReturn(Optional.of(record));

        AppointmentView replay = service.cancel("p1", 42L, "key-1", "trace-2");

        assertThat(replay).isEqualTo(original);
        verifyNoInteractions(appointments, schedules, audit);
        verify(idempotency, never()).save(any());
    }

    @Test
    void rejectsIdempotencyKeyReuseForAnotherAppointment() {
        IdempotencyRecord record = new IdempotencyRecord("p1", "key-1", "a".repeat(64));
        when(idempotency.findByUserIdAndIdempotencyKey("p1", "key-1"))
            .thenReturn(Optional.of(record));

        assertThatThrownBy(() -> service.cancel("p1", 42L, "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("幂等键内容不一致")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(appointments, schedules);
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
    }

    @Test
    void alreadyCancelledAppointmentCompletesClaimWithoutSecondCapacityRelease() {
        DoctorSchedule schedule = schedule();
        Appointment cancelled = appointment(schedule);
        cancelled.cancel(CLOCK.instant().minusSeconds(60));
        IdempotencyRecord record = processingRecord(REQUEST_HASH, "key-2");
        when(appointments.lockByIdAndPatientId(42L, "p1")).thenReturn(Optional.of(cancelled));
        when(schedules.findById(1L)).thenReturn(Optional.of(schedule));

        AppointmentView view = service.cancel("p1", 42L, "key-2", "trace-2");

        assertThat(view.status()).isEqualTo(AppointmentStatus.CANCELLED);
        assertThat(view.startsAt()).isEqualTo(Instant.parse("2026-11-25T02:00:00Z"));
        assertThat(view.cancelledAt()).isEqualTo(CLOCK.instant().minusSeconds(60));
        assertThat(schedule.getBookedCount()).isZero();
        assertThat(record.getStatus()).isEqualTo("COMPLETED");
        verify(schedules, never()).lockById(any());
        verify(schedules, never()).saveAndFlush(any());
        verify(appointments, never()).saveAndFlush(any());
        verify(audit).successWithTrace(eq("trace-2"), eq("p1"), eq("APPOINTMENT_CANCEL"), eq("APPOINTMENT"), eq("42"),
            any(AuditDetails.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-11-25T02:00:00Z", "2026-11-25T02:00:01Z"})
    void rejectsCancellationAtOrAfterClinicLocalStart(String now) {
        Clock startedClock = Clock.fixed(Instant.parse(now), ZoneId.of("Asia/Shanghai"));
        CancellationService startedService = new CancellationService(
            appointments, schedules, idempotency, audit, startedClock);
        processingRecord(REQUEST_HASH);
        DoctorSchedule schedule = schedule();
        schedule.incrementBookedCount();
        Appointment appointment = appointment(schedule);
        when(appointments.lockByIdAndPatientId(42L, "p1")).thenReturn(Optional.of(appointment));
        when(schedules.lockById(1L)).thenReturn(Optional.of(schedule));

        assertThatThrownBy(() -> startedService.cancel("p1", 42L, "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("开始时间")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
        assertThat(appointment.getStatus()).isEqualTo(AppointmentStatus.CONFIRMED);
        assertThat(schedule.getBookedCount()).isEqualTo(1);
        verify(appointments, never()).saveAndFlush(any());
        verify(schedules, never()).saveAndFlush(any());
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectsMissingAppointmentWithoutTouchingSchedule() {
        processingRecord(REQUEST_HASH);
        when(appointments.lockByIdAndPatientId(42L, "p1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel("p1", 42L, "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("不存在")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(schedules);
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectsMissingScheduleWithoutChangingAppointment() {
        processingRecord(REQUEST_HASH);
        DoctorSchedule schedule = schedule();
        Appointment appointment = appointment(schedule);
        when(appointments.lockByIdAndPatientId(42L, "p1")).thenReturn(Optional.of(appointment));
        when(schedules.lockById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel("p1", 42L, "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("排班不存在")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(appointment.getStatus()).isEqualTo(AppointmentStatus.CONFIRMED);
        verify(appointments, never()).saveAndFlush(any());
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectsUnavailableIdempotencyRecordBeforeLoadingAppointment() {
        when(idempotency.findByUserIdAndIdempotencyKey("p1", "key-1"))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel("p1", 42L, "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verifyNoInteractions(appointments, schedules);
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
    }

    @Test
    void cancellationMethodIsTransactional() throws Exception {
        assertThat(CancellationService.class.getMethod(
            "cancel", String.class, Long.class, String.class, String.class)
            .isAnnotationPresent(Transactional.class)).isTrue();
    }

    private IdempotencyRecord processingRecord(String hash) {
        return processingRecord(hash, "key-1");
    }

    private IdempotencyRecord processingRecord(String hash, String key) {
        IdempotencyRecord record = new IdempotencyRecord("p1", key, hash);
        when(idempotency.findByUserIdAndIdempotencyKey("p1", key))
            .thenReturn(Optional.of(record));
        return record;
    }

    private static Appointment appointment(DoctorSchedule schedule) {
        Appointment appointment = Appointment.confirmed("p1", schedule, "p1:1");
        ReflectionTestUtils.setField(appointment, "id", 42L);
        ReflectionTestUtils.setField(appointment, "createdAt", CLOCK.instant());
        return appointment;
    }

    private static DoctorSchedule schedule() {
        DoctorSchedule schedule = DoctorSchedule.open(
            3L, LocalDate.of(2026, 11, 25), LocalTime.of(10, 0), LocalTime.of(10, 30), 1);
        ReflectionTestUtils.setField(schedule, "id", 1L);
        return schedule;
    }
}
