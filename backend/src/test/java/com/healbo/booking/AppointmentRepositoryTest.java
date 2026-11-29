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
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataJpaTest
@Testcontainers
class AppointmentRepositoryTest {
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
    private AppointmentRepository appointments;

    @Autowired
    private IdempotencyRepository idempotency;

    @Autowired
    private AuditLogRepository auditLogs;

    @Autowired
    private DepartmentRepository departments;

    @Autowired
    private DoctorRepository doctors;

    @Autowired
    private DoctorScheduleRepository schedules;

    @Autowired
    private EntityManager entityManager;

    @Test
    void persistsConfirmedAppointmentAndFindsByPatientAndActiveKey() {
        DoctorSchedule schedule = schedule("schedule-a");
        Appointment saved = appointments.saveAndFlush(
            Appointment.confirmed("synthetic-patient", schedule, "synthetic-patient:" + schedule.getId()));
        entityManager.clear();

        assertThat(appointments.findByIdAndPatientId(saved.getId(), "synthetic-patient"))
            .hasValueSatisfying(appointment -> {
                assertThat(appointment.getAppointmentNo()).startsWith("HB");
                assertThat(appointment.getStatus()).isEqualTo(AppointmentStatus.CONFIRMED);
                assertThat(appointment.getActiveBookingKey())
                    .isEqualTo("synthetic-patient:" + schedule.getId());
                assertThat(appointment.getVersion()).isZero();
                assertThat(appointment.getCreatedAt()).isNotNull();
                assertThat(appointment.getCancelledAt()).isNull();
            });
        assertThat(appointments.findByActiveBookingKey("synthetic-patient:" + schedule.getId()))
            .hasValueSatisfying(appointment -> assertThat(appointment.getId()).isEqualTo(saved.getId()));
        assertThat(appointments.findByIdAndPatientId(saved.getId(), "another-patient")).isEmpty();
    }

    @Test
    void findsPatientAppointmentsNewestFirstAndScopedToPatient() {
        Appointment older = appointment("synthetic-patient", "schedule-a", "2027-01-01T09:00:00Z");
        Appointment newer = appointment("synthetic-patient", "schedule-b", "2027-01-02T09:00:00Z");
        appointment("another-patient", "schedule-c", "2027-01-03T09:00:00Z");
        entityManager.flush();
        entityManager.clear();

        assertThat(appointments.findByPatientIdOrderByCreatedAtDesc("synthetic-patient"))
            .extracting(Appointment::getId)
            .containsExactly(newer.getId(), older.getId());
    }

    @Test
    void ownershipLookupCanLockAppointmentForCancellation() {
        DoctorSchedule schedule = schedule("schedule-a");
        Appointment saved = appointments.saveAndFlush(Appointment.confirmed(
            "synthetic-patient", schedule, "synthetic-patient:" + schedule.getId()));
        entityManager.clear();

        Appointment locked = appointments.lockByIdAndPatientId(saved.getId(), "synthetic-patient")
            .orElseThrow();

        assertThat(locked.getId()).isEqualTo(saved.getId());
        assertThat(entityManager.getLockMode(locked)).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
        assertThat(appointments.lockByIdAndPatientId(saved.getId(), "another-patient")).isEmpty();
    }

    @Test
    void databaseRejectsDuplicateActiveBookingKey() {
        DoctorSchedule schedule = schedule("schedule-a");
        appointments.saveAndFlush(Appointment.confirmed(
            "synthetic-patient", schedule, "synthetic-patient:" + schedule.getId()));
        entityManager.clear();

        assertThatThrownBy(() -> appointments.saveAndFlush(Appointment.confirmed(
            "synthetic-patient", schedule, "synthetic-patient:" + schedule.getId())))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void cancellationClearsActiveKeyAndAllowsAnotherConfirmedAppointment() {
        DoctorSchedule schedule = schedule("schedule-a");
        Appointment first = appointments.saveAndFlush(Appointment.confirmed(
            "synthetic-patient", schedule, "synthetic-patient:" + schedule.getId()));
        first.cancel(java.time.Instant.parse("2027-01-15T08:00:00Z"));
        appointments.saveAndFlush(first);
        entityManager.clear();

        Appointment second = appointments.saveAndFlush(Appointment.confirmed(
            "synthetic-patient", schedule, "synthetic-patient:" + schedule.getId()));
        entityManager.flush();
        entityManager.clear();

        assertThat(appointments.findById(first.getId()).orElseThrow().getStatus())
            .isEqualTo(AppointmentStatus.CANCELLED);
        assertThat(appointments.findById(first.getId()).orElseThrow().getActiveBookingKey()).isNull();
        assertThat(appointments.findByActiveBookingKey("synthetic-patient:" + schedule.getId()))
            .hasValueSatisfying(appointment -> assertThat(appointment.getId()).isEqualTo(second.getId()));
        assertThatThrownBy(() -> first.cancel(java.time.Instant.now()))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void databaseRejectsMissingSchedule() {
        assertThatThrownBy(() -> entityManager.createNativeQuery(
            "INSERT INTO appointment "
                + "(appointment_no, patient_id, schedule_id, status, active_booking_key) "
                + "VALUES ('HB-SYNTHETIC-MISSING', 'synthetic-patient', 999999, "
                + "'CONFIRMED', 'synthetic-patient:999999')")
            .executeUpdate())
            .isInstanceOf(PersistenceException.class)
            .hasMessageContaining("fk_appointment_schedule");
    }

    @Test
    void databaseRejectsPendingStatus() {
        Long scheduleId = schedule("schedule-a").getId();

        assertThatThrownBy(() -> entityManager.createNativeQuery(
            "INSERT INTO appointment "
                + "(appointment_no, patient_id, schedule_id, status, active_booking_key) "
                + "VALUES ('HB-SYNTHETIC-PENDING', 'synthetic-patient', :scheduleId, 'PENDING', 'synthetic-patient:1')")
            .setParameter("scheduleId", scheduleId)
            .executeUpdate())
            .isInstanceOf(PersistenceException.class)
            .hasMessageContaining("chk_appointment_active_key");
    }

    @Test
    void idempotencyInsertIsAtomicPerUserAndKey() {
        String hash = "a".repeat(64);

        assertThat(idempotency.insertIfAbsent("synthetic-user", "key-1", hash)).isEqualTo(1);
        assertThat(idempotency.insertIfAbsent("synthetic-user", "key-1", "b".repeat(64))).isZero();
        assertThat(idempotency.insertIfAbsent("another-user", "key-1", hash)).isEqualTo(1);
        entityManager.flush();
        entityManager.clear();

        IdempotencyRecord claimed = idempotency
            .findByUserIdAndIdempotencyKey("synthetic-user", "key-1").orElseThrow();
        assertThat(entityManager.getLockMode(claimed)).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
        assertThat(claimed.getRequestHash()).isEqualTo(hash);
        assertThat(claimed.getStatus()).isEqualTo("PROCESSING");
        assertThat(claimed.getCreatedAt()).isNotNull();
        assertThat(claimed.getUpdatedAt()).isNotNull();
    }

    @ParameterizedTest
    @MethodSource("invalidIdempotencyInputs")
    void idempotencyInsertRejectsInvalidFieldsBeforeWriting(
            String userId, String key, String hash, String field) {
        assertThatThrownBy(() -> idempotency.insertIfAbsent(userId, key, hash))
            .isInstanceOfAny(IllegalArgumentException.class, InvalidDataAccessApiUsageException.class)
            .hasMessageContaining(field);
        assertThat(idempotency.count()).isZero();
    }

    private static Stream<Arguments> invalidIdempotencyInputs() {
        String validHash = "a".repeat(64);
        return Stream.of(
            Arguments.of("u".repeat(101), "key-1", validHash, "userId"),
            Arguments.of(null, "key-1", validHash, "userId"),
            Arguments.of(" ", "key-1", validHash, "userId"),
            Arguments.of("synthetic-user", null, validHash, "idempotencyKey"),
            Arguments.of("synthetic-user", "", validHash, "idempotencyKey"),
            Arguments.of("synthetic-user", " ", validHash, "idempotencyKey"),
            Arguments.of("synthetic-user", "k".repeat(101), validHash, "idempotencyKey"),
            Arguments.of("synthetic-user", "key-1", null, "requestHash"),
            Arguments.of("synthetic-user", "key-1", "", "requestHash"),
            Arguments.of("synthetic-user", "key-1", "a".repeat(63), "requestHash"),
            Arguments.of("synthetic-user", "key-1", "a".repeat(65), "requestHash"),
            Arguments.of("synthetic-user", "key-1", "g".repeat(64), "requestHash"),
            Arguments.of("synthetic-user", "key-1", "a".repeat(63) + "é", "requestHash")
        );
    }

    @Test
    void idempotencyInsertAcceptsMaximumFieldLengthsAndUppercaseHash() {
        String userId = "u".repeat(100);
        String key = "k".repeat(100);
        String hash = "A".repeat(64);

        assertThat(idempotency.insertIfAbsent(userId, key, hash)).isEqualTo(1);
        entityManager.flush();
        entityManager.clear();

        assertThat(idempotency.findByUserIdAndIdempotencyKey(userId, key))
            .hasValueSatisfying(record -> {
                assertThat(record.getUserId()).isEqualTo(userId);
                assertThat(record.getIdempotencyKey()).isEqualTo(key);
                assertThat(record.getRequestHash()).isEqualTo(hash);
            });
    }

    @Test
    void idempotencyCompletionAndAppointmentForeignKeyArePersisted() throws Exception {
        Appointment appointment = appointment("synthetic-patient", "schedule-a", "2027-01-01T09:00:00Z");
        IdempotencyRecord record = new IdempotencyRecord(
            "synthetic-patient", "key-1", "b".repeat(64));
        record.complete(appointment.getId(), "{\"synthetic\":true}");
        idempotency.saveAndFlush(record);
        entityManager.clear();

        IdempotencyRecord saved = idempotency
            .findByUserIdAndIdempotencyKey("synthetic-patient", "key-1").orElseThrow();
        assertThat(saved.getStatus()).isEqualTo("COMPLETED");
        assertThat(saved.getAppointmentId()).isEqualTo(appointment.getId());
        assertThat(new com.fasterxml.jackson.databind.ObjectMapper().readTree(saved.getResponseJson()))
            .isEqualTo(new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree("{\"synthetic\":true}"));
    }

    @Test
    void auditQueryReturnsLatestTwoHundredMatchingRecordsNewestFirst() {
        AuditLog older = audit("older", "APPOINTMENT_CREATE", "2027-01-01T09:00:00Z");
        AuditLog newest = audit("newest", "APPOINTMENT_CREATE", "2027-01-03T09:00:00Z");
        audit("other-action", "APPOINTMENT_CANCEL", "2027-01-04T09:00:00Z");
        audit("outside-range", "APPOINTMENT_CREATE", "2027-01-06T09:00:00Z");
        for (int i = 0; i < 200; i++) {
            audit("bulk-" + i, "APPOINTMENT_CREATE", "2027-01-02T09:00:00Z");
        }
        entityManager.flush();
        entityManager.clear();

        List<AuditLog> result = auditLogs.findLatest(
            "APPOINTMENT_CREATE", Instant.parse("2027-01-01T00:00:00Z"),
            Instant.parse("2027-01-05T00:00:00Z"));

        assertThat(result).hasSize(200);
        assertThat(result.getFirst().getId()).isEqualTo(newest.getId());
        assertThat(result).extracting(AuditLog::getId).doesNotContain(older.getId());
        assertThat(result).allMatch(record -> record.getAction().equals("APPOINTMENT_CREATE"));
    }

    private Appointment appointment(String patientId, String scheduleName, String createdAt) {
        DoctorSchedule schedule = schedule(scheduleName);
        Appointment appointment = Appointment.confirmed(patientId, schedule,
            patientId + ":" + schedule.getId());
        appointments.saveAndFlush(appointment);
        setCreatedAt("appointment", appointment.getId(), Instant.parse(createdAt));
        return appointment;
    }

    private AuditLog audit(String traceId, String action, String createdAt) {
        AuditLog log = AuditLog.success(traceId, "synthetic-admin", action, "APPOINTMENT", "42", null);
        auditLogs.saveAndFlush(log);
        setCreatedAt("audit_log", log.getId(), Instant.parse(createdAt));
        return log;
    }

    private void setCreatedAt(String table, Long id, Instant createdAt) {
        entityManager.createNativeQuery("UPDATE " + table + " SET created_at = :createdAt WHERE id = :id")
            .setParameter("createdAt", createdAt)
            .setParameter("id", id)
            .executeUpdate();
        entityManager.flush();
    }

    private DoctorSchedule schedule(String name) {
        Department department = departments.save(new Department("合成科室-" + name, "测试数据"));
        Doctor doctor = doctors.save(new Doctor(department.getId(), "合成医生-" + name, "主治医师", "内科"));
        return schedules.saveAndFlush(DoctorSchedule.open(
            doctor.getId(), WORK_DATE, LocalTime.of(9, 0), LocalTime.of(10, 0), 2));
    }
}
