package com.healbo.booking;

import com.healbo.common.HashUtils;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class AppointmentOwnershipTest {
    @Test
    void rejectsAnotherPatientsAppointment() {
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        DoctorScheduleRepository schedules = mock(DoctorScheduleRepository.class);
        IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
        AuditService audit = mock(AuditService.class);
        IdempotencyRecord record = new IdempotencyRecord(
            "patient-current", "key-1", HashUtils.sha256("CANCEL:patient-current:1"));
        when(idempotency.findByUserIdAndIdempotencyKey("patient-current", "key-1"))
            .thenReturn(Optional.of(record));
        when(appointments.lockByIdAndPatientId(1L, "patient-current"))
            .thenReturn(Optional.empty());

        CancellationService service = new CancellationService(
            appointments, schedules, idempotency, audit, java.time.Clock.systemUTC());

        assertThatThrownBy(() -> service.cancel(
            "patient-current", 1L, "key-1", "trace-1"
        )).isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
          .hasMessageContaining("不存在");
        verify(appointments).lockByIdAndPatientId(1L, "patient-current");
        verifyNoInteractions(schedules);
        verify(audit).failureAfterRollbackWithTrace(eq("trace-1"), eq("patient-current"), eq("APPOINTMENT_CANCEL"),
            eq("APPOINTMENT"), eq("1"), any(AuditDetails.class));
    }
}
