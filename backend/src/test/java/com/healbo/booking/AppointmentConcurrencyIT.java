package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.healbo.conversation.TriageSessionRepository;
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
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import(AppointmentConcurrencyIT.FixedClinicClock.class)
class AppointmentConcurrencyIT {
    private static final Clock CLOCK = Clock.fixed(
        Instant.parse("2026-11-26T01:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private static final LocalDate BOOKING_DATE = LocalDate.of(2026, 11, 27);
    private static final LocalTime START_TIME = LocalTime.of(9, 0);

    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @Container
    static MongoDBContainer mongo = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.data.mongodb.uri", () -> mongo.getConnectionString() + "/booking_concurrency");
    }

    @Autowired
    private AppointmentService appointments;

    @Autowired
    private CancellationService cancellations;

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private PreviewTokenService tokens;

    @Autowired private com.healbo.conversation.ChatService chat;

    @Autowired
    private DoctorScheduleRepository schedules;

    @Autowired
    private AppointmentRepository appointmentRepository;

    @Autowired
    private DepartmentRepository departments;

    @Autowired
    private DoctorRepository doctors;

    @Autowired
    private TriageSessionRepository triageSessions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired private EmergencyHoldService holds;
    @Autowired private org.springframework.transaction.PlatformTransactionManager transactions;

    @Test
    void ongoingEmergencyFromChatStopsAnAlreadyStartedBookingBeforeCapacityChanges() throws Exception {
        DoctorSchedule slot = schedule(BOOKING_DATE, START_TIME, 1);
        String patient = patientId();
        var session = chat.createConversation(patient, "合成咨询");
        String token = appointments.preview(patient, slot.getId()).previewToken();
        CountDownLatch passedInitialCheck = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            Object parsed = call.callRealMethod();
            passedInitialCheck.countDown();
            return parsed;
        }).when(tokens).parse(token);

        java.util.concurrent.CompletableFuture<AppointmentView> booking;
        try (var connection = jdbc.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement("SELECT id FROM doctor_schedule WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, slot.getId());
                try (var result = lock.executeQuery()) {
                    assertThat(result.next()).isTrue();
                }
                booking = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> appointments.create(patient, token, idempotencyKey(), traceId()));
                assertThat(passedInitialCheck.await(10, TimeUnit.SECONDS)).isTrue();
                var response = chat.sendMessage(session.getId(), patient, "10分钟前开始昏迷至今未醒");
                assertThat(response.triage().result().requiresEmergencyCare()).isTrue();
                assertThat(response.exchange()).hasSize(2);
                assertThat(holds.isBlocked(patient)).isTrue();
                assertThat(booking.isDone()).isFalse();
            } finally {
                connection.rollback();
            }
        }
        assertThatThrownBy(() -> booking.get(15, TimeUnit.SECONDS))
            .hasCauseInstanceOf(AppointmentService.EmergencyCareRequiredException.class);
        assertThat(count("SELECT COUNT(*) FROM appointment WHERE schedule_id = ?", slot.getId())).isZero();
        assertThat(count("SELECT booked_count FROM doctor_schedule WHERE id = ?", slot.getId())).isZero();
    }

    @Test
    void lockingDecisionSeesAConcurrentHoldEvenAfterConsistentRead() {
        String patient = patientId();
        new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(tx -> {
            assertThat(holds.isBlocked(patient)).isFalse();
            java.util.concurrent.CompletableFuture.runAsync(
                () -> holds.recordEmergency(patient, "DETERMINISTIC_RULE")).orTimeout(10, TimeUnit.SECONDS).join();
            assertThat(holds.lockAndCheck(patient)).isTrue();
        });
    }

    private Doctor doctor;

    @BeforeEach
    void seedSyntheticDoctor() {
        cleanData();
        String suffix = syntheticSuffix();
        Department department = departments.saveAndFlush(new Department(
            "并发测试科室-" + suffix, "Booking Task 6 synthetic data"));
        doctor = doctors.saveAndFlush(new Doctor(
            department.getId(), "并发测试医生-" + suffix, "主治医师", "内科"));
    }

    @AfterEach
    void cleanSyntheticData() {
        cleanData();
    }

    @Test
    void onlyOnePatientCanBookTheLastSlot() throws Exception {
        assertThat(AopUtils.isAopProxy(appointments)).isTrue();
        DoctorSchedule schedule = schedule(BOOKING_DATE, START_TIME, 1);
        String firstPatient = patientId();
        String secondPatient = patientId();
        String firstToken = appointments.preview(firstPatient, schedule.getId()).previewToken();
        String secondToken = appointments.preview(secondPatient, schedule.getId()).previewToken();
        String firstKey = idempotencyKey();
        String secondKey = idempotencyKey();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Future<BookingAttempt> first = pool.submit(() -> createAfterStart(
                ready, start, firstPatient, firstToken, firstKey));
            Future<BookingAttempt> second = pool.submit(() -> createAfterStart(
                ready, start, secondPatient, secondToken, secondKey));

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<BookingAttempt> attempts = List.of(
                first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));

            assertThat(attempts).extracting(BookingAttempt::status)
                .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
            assertThat(attempts).filteredOn(attempt -> attempt.status() == HttpStatus.OK)
                .singleElement().extracting(BookingAttempt::appointment).isNotNull();
            assertThat(count("SELECT COUNT(*) FROM appointment WHERE schedule_id = ?", schedule.getId()))
                .isEqualTo(1);
            assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(1, "FULL"));
            assertThat(count("SELECT COUNT(*) FROM audit_log WHERE action = 'APPOINTMENT_CREATE' AND result = 'SUCCESS'"))
                .isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM audit_log WHERE action = 'APPOINTMENT_CREATE' AND result = 'FAILURE'"))
                .isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM idempotency_record")).isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE status = 'COMPLETED'"))
                .isEqualTo(1);
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void sequentialRetryReturnsTheSameAppointmentWithoutAnotherBooking() {
        DoctorSchedule schedule = schedule(BOOKING_DATE, START_TIME, 1);
        String patient = patientId();
        String token = appointments.preview(patient, schedule.getId()).previewToken();
        String key = idempotencyKey();

        AppointmentView first = appointments.create(patient, token, key, traceId());
        AppointmentView replay = appointments.create(patient, token, key, traceId());

        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(replay.appointmentNo()).isEqualTo(first.appointmentNo());
        assertThat(replay.startsAt()).isEqualTo(first.startsAt());
        assertThat(replay.status()).isEqualTo(first.status());
        assertThat(count("SELECT COUNT(*) FROM appointment WHERE patient_id = ?", patient)).isEqualTo(1);
        assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(1, "FULL"));
        assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE user_id = ? AND idempotency_key = ?",
            patient, key)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE actor_id = ? AND action = 'APPOINTMENT_CREATE'",
            patient)).isEqualTo(1);
    }

    @Test
    void concurrentRetryReturnsOneAppointmentIdToBothCallers() throws Exception {
        DoctorSchedule schedule = schedule(BOOKING_DATE, START_TIME, 1);
        String patient = patientId();
        String token = appointments.preview(patient, schedule.getId()).previewToken();
        String key = idempotencyKey();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Future<BookingAttempt> first = pool.submit(() -> createAfterStart(
                ready, start, patient, token, key));
            Future<BookingAttempt> second = pool.submit(() -> createAfterStart(
                ready, start, patient, token, key));

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            BookingAttempt firstAttempt = first.get(20, TimeUnit.SECONDS);
            BookingAttempt secondAttempt = second.get(20, TimeUnit.SECONDS);

            assertThat(firstAttempt.status()).isEqualTo(HttpStatus.OK);
            assertThat(secondAttempt.status()).isEqualTo(HttpStatus.OK);
            assertThat(secondAttempt.appointment().id()).isEqualTo(firstAttempt.appointment().id());
            assertThat(secondAttempt.appointment().appointmentNo())
                .isEqualTo(firstAttempt.appointment().appointmentNo());
            assertThat(count("SELECT COUNT(*) FROM appointment WHERE patient_id = ?", patient)).isEqualTo(1);
            assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(1, "FULL"));
            assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE user_id = ? AND status = 'COMPLETED'",
                patient)).isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM audit_log WHERE actor_id = ? AND action = 'APPOINTMENT_CREATE'",
                patient)).isEqualTo(1);
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void sameIdempotencyKeyWithDifferentTokenConflictsWithoutSecondAppointment() {
        DoctorSchedule firstSchedule = schedule(BOOKING_DATE, START_TIME, 1);
        DoctorSchedule secondSchedule = schedule(BOOKING_DATE, LocalTime.of(10, 0), 1);
        String patient = patientId();
        String firstToken = appointments.preview(patient, firstSchedule.getId()).previewToken();
        String secondToken = tokens.issue(patient, secondSchedule.getId());
        String key = idempotencyKey();
        AppointmentView first = appointments.create(patient, firstToken, key, traceId());

        assertStatusThrown(() -> appointments.create(patient, secondToken, key, traceId()),
            HttpStatus.CONFLICT);

        assertThat(count("SELECT COUNT(*) FROM appointment WHERE patient_id = ?", patient)).isEqualTo(1);
        assertThat(appointmentRepository.findById(first.id()).orElseThrow().getScheduleId())
            .isEqualTo(firstSchedule.getId());
        assertThat(scheduleState(firstSchedule.getId())).isEqualTo(new ScheduleState(1, "FULL"));
        assertThat(scheduleState(secondSchedule.getId())).isEqualTo(new ScheduleState(0, "OPEN"));
        assertThat(jdbc.queryForObject(
            "SELECT appointment_id FROM idempotency_record WHERE user_id = ? AND idempotency_key = ?",
            Long.class, patient, key)).isEqualTo(first.id());
        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE result = 'SUCCESS' AND actor_id = ?", patient)).isEqualTo(1);
    }

    @Test
    void repeatedCancellationWithSameKeyReleasesCapacityOnlyOnce() {
        DoctorSchedule schedule = schedule(BOOKING_DATE, START_TIME, 1);
        String patient = patientId();
        String token = appointments.preview(patient, schedule.getId()).previewToken();
        AppointmentView booked = appointments.create(patient, token, idempotencyKey(), traceId());
        String cancellationKey = idempotencyKey();

        AppointmentView first = cancellations.cancel(patient, booked.id(), cancellationKey, traceId());
        AppointmentView replay = cancellations.cancel(patient, booked.id(), cancellationKey, traceId());

        assertThat(first.status()).isEqualTo(AppointmentStatus.CANCELLED);
        assertThat(replay).isEqualTo(first);
        assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(0, "OPEN"));
        assertThat(appointmentRepository.findById(booked.id()).orElseThrow().getStatus())
            .isEqualTo(AppointmentStatus.CANCELLED);
        assertThat(count("SELECT COUNT(*) FROM appointment WHERE patient_id = ?", patient)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE actor_id = ? AND action = 'APPOINTMENT_CANCEL'",
            patient)).isEqualTo(1);
    }

    @Test
    void newCancellationKeyOnAlreadyCancelledAppointmentDoesNotReleaseCapacityAgain() {
        DoctorSchedule schedule = schedule(BOOKING_DATE, START_TIME, 1);
        String patient = patientId();
        String token = appointments.preview(patient, schedule.getId()).previewToken();
        AppointmentView booked = appointments.create(patient, token, idempotencyKey(), traceId());
        AppointmentView first = cancellations.cancel(patient, booked.id(), idempotencyKey(), traceId());

        AppointmentView second = cancellations.cancel(patient, booked.id(), idempotencyKey(), traceId());

        assertThat(second.id()).isEqualTo(booked.id());
        assertThat(second.status()).isEqualTo(AppointmentStatus.CANCELLED);
        assertThat(second.cancelledAt()).isEqualTo(first.cancelledAt());
        assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(0, "OPEN"));
        assertThat(count("SELECT COUNT(*) FROM appointment WHERE patient_id = ?", patient)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE user_id = ? AND status = 'COMPLETED'",
            patient)).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE actor_id = ? AND action = 'APPOINTMENT_CANCEL'",
            patient)).isEqualTo(2);
    }

    @ParameterizedTest
    @MethodSource("nonCancellableStartTimes")
    void cancellationAtOrAfterStartReturnsUnprocessableEntity(LocalTime startTime) {
        DoctorSchedule schedule = schedule(LocalDate.of(2026, 11, 26), startTime, 1);
        String patient = patientId();
        schedule.incrementBookedCount();
        schedules.saveAndFlush(schedule);
        Appointment appointment = appointmentRepository.saveAndFlush(Appointment.confirmed(
            patient, schedule, patient + ":" + schedule.getId()));
        String key = idempotencyKey();

        assertStatusThrown(() -> cancellations.cancel(patient, appointment.getId(), key, traceId()),
            HttpStatus.UNPROCESSABLE_ENTITY);

        assertThat(appointmentRepository.findById(appointment.getId()).orElseThrow().getStatus())
            .isEqualTo(AppointmentStatus.CONFIRMED);
        assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(1, "FULL"));
        assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE user_id = ? AND idempotency_key = ?",
            patient, key)).isZero();
        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE result = 'SUCCESS' AND actor_id = ?", patient)).isZero();
    }

    @Test
    void anotherPatientCannotReadOrCancelAnAppointment() {
        DoctorSchedule schedule = schedule(BOOKING_DATE, START_TIME, 1);
        String owner = patientId();
        String otherPatient = patientId();
        String token = appointments.preview(owner, schedule.getId()).previewToken();
        AppointmentView booked = appointments.create(owner, token, idempotencyKey(), traceId());
        String otherKey = idempotencyKey();

        assertStatusThrown(() -> appointments.get(otherPatient, booked.id()), HttpStatus.NOT_FOUND);
        assertThat(appointments.list(otherPatient)).isEmpty();
        assertStatusThrown(() -> cancellations.cancel(otherPatient, booked.id(), otherKey, traceId()),
            HttpStatus.NOT_FOUND);

        assertThat(appointments.get(owner, booked.id()).status()).isEqualTo(AppointmentStatus.CONFIRMED);
        assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(1, "FULL"));
        assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE user_id = ? AND idempotency_key = ?",
            otherPatient, otherKey)).isZero();
        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE result = 'SUCCESS' AND actor_id = ?", otherPatient)).isZero();
    }

    private BookingAttempt createAfterStart(
            CountDownLatch ready,
            CountDownLatch start,
            String patient,
            String token,
            String key
    ) throws InterruptedException {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Timed out waiting for the concurrent start signal");
        }
        try {
            return new BookingAttempt(HttpStatus.OK, appointments.create(patient, token, key, traceId()));
        } catch (ResponseStatusException exception) {
            return new BookingAttempt(exception.getStatusCode(), null);
        }
    }

    private DoctorSchedule schedule(LocalDate date, LocalTime startTime, int capacity) {
        return schedules.saveAndFlush(DoctorSchedule.open(
            doctor.getId(), date, startTime, startTime.plusMinutes(30), capacity));
    }

    private ScheduleState scheduleState(Long scheduleId) {
        return jdbc.queryForObject(
            "SELECT booked_count, status FROM doctor_schedule WHERE id = ?",
            (rs, rowNum) -> new ScheduleState(rs.getInt("booked_count"), rs.getString("status")),
            scheduleId);
    }

    private int count(String sql, Object... arguments) {
        return jdbc.queryForObject(sql, Integer.class, arguments);
    }

    private void cleanData() {
        triageSessions.deleteAll();
        jdbc.update("DELETE FROM audit_log");
        jdbc.update("DELETE FROM idempotency_record");
        jdbc.update("DELETE FROM appointment");
        jdbc.update("DELETE FROM doctor_schedule");
        jdbc.update("DELETE FROM doctor");
        jdbc.update("DELETE FROM department");
    }

    private static void assertStatusThrown(Runnable action, HttpStatus expectedStatus) {
        assertThatThrownBy(action::run)
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(expectedStatus));
    }

    private static Stream<LocalTime> nonCancellableStartTimes() {
        return Stream.of(LocalTime.of(9, 0), LocalTime.of(8, 30));
    }

    private static String patientId() {
        return "task6-patient-" + UUID.randomUUID();
    }

    private static String idempotencyKey() {
        return "task6-key-" + UUID.randomUUID();
    }

    private static String traceId() {
        return "task6-trace-" + UUID.randomUUID();
    }

    private static String syntheticSuffix() {
        return UUID.randomUUID().toString();
    }

    private record BookingAttempt(HttpStatusCode status, AppointmentView appointment) {}

    private record ScheduleState(int bookedCount, String status) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClinicClock {
        @Bean
        @Primary
        Clock bookingTask6Clock() {
            return CLOCK;
        }
    }
}
