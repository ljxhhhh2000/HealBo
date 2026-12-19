package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healbo.common.HashUtils;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class ProviderLifecycleBookingTest {
    private static final Clock CLOCK = Clock.fixed(
        Instant.parse("2026-11-24T01:00:00Z"), ZoneId.of("Asia/Shanghai"));

    @Mock private PreviewTokenService tokens;
    @Mock private DoctorScheduleRepository schedules;
    @Mock private AppointmentRepository appointments;
    @Mock private IdempotencyRepository idempotency;
    @Mock private AuditService audit;
    @Mock private BookingSafetyService safety;
    @Mock private DoctorRepository doctors;
    @Mock private DepartmentRepository departments;
    @Mock private Clock clock;
    @InjectMocks private AppointmentService service;

    private DoctorSchedule schedule;

    @BeforeEach
    void setUp() {
        when(clock.getZone()).thenReturn(CLOCK.getZone());
        schedule = DoctorSchedule.open(
            7L, LocalDate.of(2026, 11, 25), LocalTime.of(10, 0), LocalTime.of(10, 30), 2);
        ReflectionTestUtils.setField(schedule, "id", 30L);
    }

    @Test
    void previewRejectsInactiveDoctor() {
        when(clock.instant()).thenReturn(CLOCK.instant());
        when(schedules.findById(30L)).thenReturn(Optional.of(schedule));
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor(false)));

        assertThatThrownBy(() -> service.preview("p1", 30L))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("停用")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
        verify(tokens, never()).issue(any(), any());
    }

    @Test
    void previewRejectsInactiveDepartment() {
        when(clock.instant()).thenReturn(CLOCK.instant());
        when(schedules.findById(30L)).thenReturn(Optional.of(schedule));
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor(true)));
        when(departments.findByIdAndActiveTrue(3L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.preview("p1", 30L))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("停用");
        verify(tokens, never()).issue(any(), any());
    }

    @Test
    void createRejectsInactiveDoctorAfterLockingScheduleWithoutWritingAppointment() {
        when(clock.instant()).thenReturn(CLOCK.instant());
        PreviewTokenPayload preview = new PreviewTokenPayload(
            "p1", 30L, Instant.parse("2026-11-24T10:10:00Z"));
        IdempotencyRecord record = new IdempotencyRecord(
            "p1", "key-1", HashUtils.sha256("CREATE:p1:token"));
        when(tokens.parse("token")).thenReturn(preview);
        when(idempotency.findByUserIdAndIdempotencyKey("p1", "key-1"))
            .thenReturn(Optional.of(record));
        when(schedules.lockById(30L)).thenReturn(Optional.of(schedule));
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor(false)));

        assertThatThrownBy(() -> service.create("p1", "token", "key-1", "trace-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("停用");

        verify(appointments, never()).saveAndFlush(any());
        verify(schedules, never()).saveAndFlush(any());
        verify(audit).failureAfterRollbackWithTrace(any(), any(), any(), any(), any(), any());
    }

    @Test
    void existingConfirmedAppointmentRemainsReadableAfterScheduleAndProviderDeactivation() {
        schedule.close();
        Appointment appointment = Appointment.confirmed("p1", schedule, "p1:30");
        ReflectionTestUtils.setField(appointment, "id", 42L);
        ReflectionTestUtils.setField(appointment, "createdAt", CLOCK.instant());
        when(appointments.findByPatientIdOrderByCreatedAtDesc("p1")).thenReturn(List.of(appointment));
        when(schedules.findAllById(List.of(30L))).thenReturn(List.of(schedule));

        List<AppointmentView> result = service.list("p1");

        assertThat(result).singleElement().satisfies(view -> {
            assertThat(view.status()).isEqualTo(AppointmentStatus.CONFIRMED);
            assertThat(view.schedule().status()).isEqualTo(ScheduleStatus.CLOSED);
        });
        verifyNoInteractions(doctors, departments);
    }

    private Doctor doctor(boolean active) {
        Doctor doctor = new Doctor(3L, "合成医生", "主治医师", "内科");
        ReflectionTestUtils.setField(doctor, "id", 7L);
        ReflectionTestUtils.setField(doctor, "active", active);
        return doctor;
    }
}
