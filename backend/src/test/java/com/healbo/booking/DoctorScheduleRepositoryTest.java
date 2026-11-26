package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.hospital.Doctor;
import com.healbo.hospital.DoctorRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataJpaTest
@Testcontainers
class DoctorScheduleRepositoryTest {
    private static final LocalDate WORK_DATE = LocalDate.of(2027, 1, 15);

    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

    @Autowired
    private DoctorScheduleRepository schedules;

    @Autowired
    private DepartmentRepository departments;

    @Autowired
    private DoctorRepository doctors;

    @Autowired
    private EntityManager entityManager;

    @Test
    void persistsScheduleWithAuditFieldsAndOptimisticVersion() {
        Doctor doctor = doctor("合成医生");

        DoctorSchedule saved = schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(9, 0), LocalTime.of(10, 0), 3));
        entityManager.flush();
        entityManager.clear();

        assertThat(schedules.findById(saved.getId())).hasValueSatisfying(schedule -> {
            assertThat(schedule.getDoctorId()).isEqualTo(doctor.getId());
            assertThat(schedule.getWorkDate()).isEqualTo(WORK_DATE);
            assertThat(schedule.getStatus()).isEqualTo(ScheduleStatus.OPEN);
            assertThat(schedule.getCapacity()).isEqualTo(3);
            assertThat(schedule.getBookedCount()).isZero();
            assertThat(schedule.getVersion()).isZero();
            assertThat(schedule.getCreatedAt()).isNotNull();
            assertThat(schedule.getUpdatedAt()).isNotNull();
        });

        DoctorSchedule updated = schedules.findById(saved.getId()).orElseThrow();
        updated.close();
        schedules.saveAndFlush(updated);
        entityManager.clear();

        assertThat(schedules.findById(saved.getId()))
            .hasValueSatisfying(schedule -> {
                assertThat(schedule.getStatus()).isEqualTo(ScheduleStatus.CLOSED);
                assertThat(schedule.getVersion()).isEqualTo(1);
            });
    }

    @Test
    void findsOnlyOpenSchedulesForDateOrderedByStartTime() {
        Doctor doctor = doctor("合成医生");
        DoctorSchedule later = schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(10, 0), LocalTime.of(11, 0), 2));
        DoctorSchedule full = schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(11, 0), LocalTime.of(12, 0), 1));
        full.incrementBookedCount();
        DoctorSchedule closed = schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(12, 0), LocalTime.of(13, 0), 1));
        closed.close();
        DoctorSchedule earlier = schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(9, 0), LocalTime.of(10, 0), 2));
        schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE.plusDays(1), LocalTime.of(8, 0), LocalTime.of(9, 0), 2));
        entityManager.flush();
        entityManager.clear();

        assertThat(schedules.findByWorkDateAndStatusOrderByStartTimeAsc(
            WORK_DATE, ScheduleStatus.OPEN))
            .extracting(DoctorSchedule::getId)
            .containsExactly(earlier.getId(), later.getId());
        assertThat(schedules.findByDoctorIdAndWorkDateOrderByStartTimeAsc(
            doctor.getId(), WORK_DATE))
            .extracting(DoctorSchedule::getId)
            .containsExactly(earlier.getId(), later.getId(), full.getId(), closed.getId());
    }

    @Test
    void findsOpenSchedulesOnlyForActiveDoctorsInDepartment() {
        Department department = departments.save(new Department("目标科室", "测试数据"));
        Department otherDepartment = departments.save(new Department("其他科室", "测试数据"));
        Doctor doctor = doctors.save(new Doctor(department.getId(), "目标医生", "主治医师", "内科"));
        Doctor otherDoctor = doctors.save(new Doctor(
            otherDepartment.getId(), "其他医生", "主治医师", "内科"));
        DoctorSchedule later = schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(10, 0), LocalTime.of(11, 0), 2));
        DoctorSchedule full = schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(11, 0), LocalTime.of(12, 0), 1));
        full.incrementBookedCount();
        DoctorSchedule closed = schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(12, 0), LocalTime.of(13, 0), 1));
        closed.close();
        DoctorSchedule earlier = schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(9, 0), LocalTime.of(10, 0), 2));
        schedules.save(DoctorSchedule.open(
            otherDoctor.getId(), WORK_DATE, LocalTime.of(8, 0), LocalTime.of(9, 0), 2));
        schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE.plusDays(1), LocalTime.of(8, 0), LocalTime.of(9, 0), 2));
        entityManager.flush();
        entityManager.clear();

        assertThat(schedules.findOpenByDepartmentAndWorkDate(department.getId(), WORK_DATE))
            .extracting(DoctorSchedule::getId)
            .containsExactly(earlier.getId(), later.getId());
    }

    @Test
    void locksScheduleForLaterBookingTransactions() {
        Doctor doctor = doctor("合成医生");
        DoctorSchedule saved = schedules.save(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(9, 0), LocalTime.of(10, 0), 1));
        entityManager.flush();
        entityManager.clear();

        DoctorSchedule locked = schedules.lockById(saved.getId()).orElseThrow();

        assertThat(locked.getId()).isEqualTo(saved.getId());
        assertThat(entityManager.getLockMode(locked)).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
    }

    @Test
    void rejectsDuplicateDoctorDateAndStartTime() {
        Doctor doctor = doctor("合成医生");
        schedules.saveAndFlush(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(9, 0), LocalTime.of(10, 0), 1));
        entityManager.clear();

        assertThatThrownBy(() -> schedules.saveAndFlush(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(9, 0), LocalTime.of(11, 0), 2)))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsNonPositiveCapacity() {
        Long doctorId = doctor("合成医生").getId();

        assertThatThrownBy(() -> insertNative(
            doctorId, LocalTime.of(9, 0), LocalTime.of(10, 0), 0, 0))
            .isInstanceOf(PersistenceException.class)
            .hasMessageContaining("chk_schedule_capacity");
    }

    @Test
    void databaseRejectsBookedCountAboveCapacity() {
        Long doctorId = doctor("合成医生").getId();

        assertThatThrownBy(() -> insertNative(
            doctorId, LocalTime.of(9, 0), LocalTime.of(10, 0), 1, 2))
            .isInstanceOf(PersistenceException.class)
            .hasMessageContaining("chk_schedule_booked_count");
    }

    @Test
    void databaseRejectsNonIncreasingTimeRange() {
        Long doctorId = doctor("合成医生").getId();

        assertThatThrownBy(() -> insertNative(
            doctorId, LocalTime.of(10, 0), LocalTime.of(9, 0), 1, 0))
            .isInstanceOf(PersistenceException.class)
            .hasMessageContaining("chk_schedule_time");
    }

    @Test
    void databaseRejectsMissingDoctor() {
        assertThatThrownBy(() -> insertNative(
            999999L, LocalTime.of(9, 0), LocalTime.of(10, 0), 1, 0))
            .isInstanceOf(PersistenceException.class)
            .hasMessageContaining("fk_schedule_doctor");
    }

    private Doctor doctor(String name) {
        Department department = departments.save(new Department("合成科室", "测试数据"));
        return doctors.save(new Doctor(department.getId(), name, "主治医师", "内科"));
    }

    private void insertNative(
            Long doctorId,
            LocalTime startTime,
            LocalTime endTime,
            int capacity,
            int bookedCount
    ) {
        entityManager.createNativeQuery(
            "INSERT INTO doctor_schedule "
                + "(doctor_id, work_date, start_time, end_time, capacity, booked_count, status) "
                + "VALUES (:doctorId, :workDate, :startTime, :endTime, :capacity, :bookedCount, 'OPEN')")
            .setParameter("doctorId", doctorId)
            .setParameter("workDate", WORK_DATE)
            .setParameter("startTime", startTime)
            .setParameter("endTime", endTime)
            .setParameter("capacity", capacity)
            .setParameter("bookedCount", bookedCount)
            .executeUpdate();
        entityManager.flush();
    }
}
