package com.healbo.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.healbo.booking.AppointmentStatus;
import com.healbo.booking.AppointmentView;
import com.healbo.booking.ScheduleStatus;
import com.healbo.booking.ScheduleView;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;

class HashJsonUtilsTest {
    @Test
    void computesKnownSha256ForUtf8Input() {
        assertThat(HashUtils.sha256("abc"))
            .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(HashUtils.sha256("患者:预览"))
            .isEqualTo("109d80aa9dfb5a4256fed908fead281aed25ecd246e66ad3af88d14925d2c47d");
    }

    @Test
    void roundTripsAppointmentViewIncludingScheduleAndInstants() {
        ScheduleView schedule = new ScheduleView(
            7L, 3L, LocalDate.of(2026, 11, 25), LocalTime.of(9, 0), LocalTime.of(9, 30),
            2, 1, ScheduleStatus.OPEN);
        AppointmentView view = new AppointmentView(
            42L, "HB20261124ABCDEF123456", "patient-1", 7L, schedule,
            Instant.parse("2026-11-25T09:00:00Z"),
            AppointmentStatus.CONFIRMED, Instant.parse("2026-11-24T02:00:00Z"), null);

        AppointmentView restored = JsonUtils.read(JsonUtils.write(view), AppointmentView.class);

        assertThat(restored).isEqualTo(view);
    }

    @Test
    void rejectsMalformedJsonRatherThanReturningPartialData() {
        assertThatThrownBy(() -> JsonUtils.read("{invalid", AppointmentView.class))
            .isInstanceOf(IllegalStateException.class)
            .hasCauseInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
    }
}
