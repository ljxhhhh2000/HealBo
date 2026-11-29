package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;

class DoctorScheduleTest {
    @Test
    void rejectsNonPositiveCapacity() {
        assertThatThrownBy(() -> DoctorSchedule.open(
            1L, LocalDate.now().plusDays(1),
            LocalTime.of(9, 0), LocalTime.of(10, 0), 0
        )).isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("capacity");
    }

    @Test
    void pastScheduleIsNotBookable() {
        DoctorSchedule schedule = DoctorSchedule.open(
            1L, LocalDate.now().minusDays(1),
            LocalTime.of(9, 0), LocalTime.of(10, 0), 1
        );
        assertThat(schedule.isBookable(LocalDateTime.now())).isFalse();
    }

    @Test
    void rejectsNonIncreasingTimeRange() {
        assertThatThrownBy(() -> DoctorSchedule.open(
            1L, LocalDate.now().plusDays(1),
            LocalTime.of(10, 0), LocalTime.of(10, 0), 1
        )).isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("endTime");
    }

    @Test
    void openScheduleStartsEmptyAndBookableBeforeStartTime() {
        LocalDate date = LocalDate.now().plusDays(1);
        DoctorSchedule schedule = DoctorSchedule.open(
            7L, date, LocalTime.of(9, 0), LocalTime.of(10, 0), 2
        );

        assertThat(schedule.getDoctorId()).isEqualTo(7L);
        assertThat(schedule.getWorkDate()).isEqualTo(date);
        assertThat(schedule.getStartTime()).isEqualTo(LocalTime.of(9, 0));
        assertThat(schedule.getEndTime()).isEqualTo(LocalTime.of(10, 0));
        assertThat(schedule.getCapacity()).isEqualTo(2);
        assertThat(schedule.getBookedCount()).isZero();
        assertThat(schedule.getStatus()).isEqualTo(ScheduleStatus.OPEN);
        assertThat(schedule.isBookable(LocalDateTime.of(date, LocalTime.of(8, 59)))).isTrue();
        assertThat(schedule.isBookable(LocalDateTime.of(date, LocalTime.of(9, 0)))).isFalse();
    }

    @Test
    void incrementFillsCapacityAndPreventsOverbooking() {
        LocalDate date = LocalDate.now().plusDays(1);
        DoctorSchedule schedule = DoctorSchedule.open(
            1L, date, LocalTime.of(9, 0), LocalTime.of(10, 0), 1
        );

        schedule.incrementBookedCount();

        assertThat(schedule.getBookedCount()).isEqualTo(1);
        assertThat(schedule.getStatus()).isEqualTo(ScheduleStatus.FULL);
        assertThat(schedule.isBookable(LocalDateTime.of(date, LocalTime.of(8, 0)))).isFalse();
        assertThatThrownBy(schedule::incrementBookedCount)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("capacity");
    }

    @Test
    void decrementReopensFullScheduleAndRejectsNegativeBookedCount() {
        LocalDate date = LocalDate.now().plusDays(1);
        DoctorSchedule schedule = DoctorSchedule.open(
            1L, date, LocalTime.of(9, 0), LocalTime.of(10, 0), 1
        );
        assertThatThrownBy(schedule::decrementBookedCount)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("bookedCount");

        schedule.incrementBookedCount();
        schedule.decrementBookedCount();

        assertThat(schedule.getBookedCount()).isZero();
        assertThat(schedule.getStatus()).isEqualTo(ScheduleStatus.OPEN);
    }

    @Test
    void closedScheduleCannotBeBookedOrIncremented() {
        LocalDate date = LocalDate.now().plusDays(1);
        DoctorSchedule schedule = DoctorSchedule.open(
            1L, date, LocalTime.of(9, 0), LocalTime.of(10, 0), 1
        );
        schedule.close();

        assertThat(schedule.getStatus()).isEqualTo(ScheduleStatus.CLOSED);
        assertThat(schedule.isBookable(LocalDateTime.of(date, LocalTime.of(8, 0)))).isFalse();
        assertThatThrownBy(schedule::incrementBookedCount)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("OPEN");
    }
}
