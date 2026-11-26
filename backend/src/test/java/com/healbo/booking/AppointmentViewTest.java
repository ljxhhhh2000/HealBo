package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

class AppointmentViewTest {
    @ParameterizedTest
    @CsvSource({
        "UTC, 2026-11-25T09:00:00Z",
        "America/Los_Angeles, 2026-11-25T17:00:00Z",
        "Asia/Tokyo, 2026-11-25T00:00:00Z"
    })
    void computesStartsAtFromClinicWallTimeAndClinicZone(String clinicZone, String expectedStartsAt) {
        DoctorSchedule schedule = DoctorSchedule.open(
            3L, LocalDate.of(2026, 11, 25), LocalTime.of(9, 0), LocalTime.of(9, 30), 1);
        ReflectionTestUtils.setField(schedule, "id", 1L);
        Appointment appointment = Appointment.confirmed("p1", schedule, "p1:1");

        AppointmentView view = AppointmentView.from(appointment, schedule, ZoneId.of(clinicZone));

        assertThat(view.startsAt()).isEqualTo(Instant.parse(expectedStartsAt));
    }
}
