package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.ai.TriageResult;
import com.healbo.common.ApiErrorCoded;
import com.healbo.conversation.ConversationDocument;
import com.healbo.conversation.ConversationRepository;
import com.healbo.conversation.MessageDocument;
import com.healbo.conversation.MessageRepository;
import com.healbo.conversation.TriageSessionDocument;
import com.healbo.conversation.TriageSessionRepository;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.hospital.Doctor;
import com.healbo.hospital.DoctorRepository;
import com.healbo.identity.CurrentUser;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureMockMvc
@Testcontainers
@Import(BookingFailureIT.FixedClinicClock.class)
class BookingFailureIT {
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
        registry.add("spring.data.mongodb.uri", () -> mongo.getConnectionString() + "/booking_failure");
    }

    @Autowired
    private AppointmentService appointments;

    @Autowired
    private PreviewTokenService tokens;

    @Autowired
    private DoctorScheduleRepository schedules;

    @Autowired
    private AppointmentRepository appointmentRepository;

    @MockitoSpyBean
    private IdempotencyRepository idempotencies;

    @Autowired
    private DepartmentRepository departments;

    @Autowired
    private DoctorRepository doctors;

    @Autowired
    private TriageSessionRepository triageSessions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ConversationRepository conversations;

    @MockitoBean
    private MessageRepository messages;

    private Doctor doctor;

    @BeforeEach
    void seedSyntheticDoctor() {
        cleanData();
        String suffix = syntheticSuffix();
        Department department = departments.saveAndFlush(new Department(
            "故障测试科室-" + suffix, "Booking Task 6 synthetic data"));
        doctor = doctors.saveAndFlush(new Doctor(
            department.getId(), "故障测试医生-" + suffix, "主治医师", "内科"));
    }

    @AfterEach
    void cleanSyntheticData() {
        cleanData();
    }

    @Test
    void midTransactionFailureRollsBackAppointmentCapacityIdempotencyCompletionAndAudit() {
        assertThat(AopUtils.isAopProxy(appointments)).isTrue();
        DoctorSchedule schedule = schedule(1);
        String patient = patientId();
        String token = tokens.issue(patient, schedule.getId());
        String key = idempotencyKey();
        String trace = traceId();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            appointments.create(patient, token, key, trace);
            entityManager.flush();

            assertThat(count("SELECT COUNT(*) FROM appointment WHERE patient_id = ?", patient)).isEqualTo(1);
            assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(1, "FULL"));
            assertThat(jdbc.queryForObject(
                "SELECT status FROM idempotency_record WHERE user_id = ? AND idempotency_key = ?",
                String.class, patient, key)).isEqualTo("COMPLETED");
            assertThat(count("SELECT COUNT(*) FROM audit_log WHERE trace_id = ?", trace)).isEqualTo(1);
            throw new ForcedMidTransactionFailure();
        })).isInstanceOf(ForcedMidTransactionFailure.class)
            .hasMessageContaining("forced failure after all booking writes");

        assertThat(count("SELECT COUNT(*) FROM appointment WHERE patient_id = ?", patient)).isZero();
        assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(0, "OPEN"));
        assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE user_id = ? AND idempotency_key = ?",
            patient, key)).isZero();
        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE trace_id = ?", trace)).isZero();
    }

    @Test
    void directRestBookingSucceedsWhileMongoConversationWritesAreUnavailable() throws Exception {
        DoctorSchedule schedule = schedule(1);
        String patient = patientId();
        String token = tokens.issue(patient, schedule.getId());
        String key = idempotencyKey();
        String trace = traceId();
        seedTriage(patient, false);
        forceConversationOutage();
        org.mockito.Mockito.when(accounts.sessionValid(any())).thenReturn(true);

        MvcResult result = mvc.perform(post("/api/me/appointments")
                .header("Idempotency-Key", key)
                .header("X-Trace-Id", trace)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CreateAppointmentRequest(token)))
                .sessionAttr(com.healbo.identity.SessionActivityFilter.LAST_ACTION, System.currentTimeMillis())
                .with(user(currentPatient(patient)))
                .with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.patientId").value(patient))
            .andExpect(jsonPath("$.status").value("CONFIRMED"))
            .andReturn();

        AppointmentView booked = objectMapper.readValue(
            result.getResponse().getContentAsString(), AppointmentView.class);
        assertThat(booked.scheduleId()).isEqualTo(schedule.getId());
        assertThat(appointmentRepository.findById(booked.id()).orElseThrow().getStatus())
            .isEqualTo(AppointmentStatus.CONFIRMED);
        assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(1, "FULL"));
        assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE user_id = ? AND status = 'COMPLETED'",
            patient)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE trace_id = ? AND result = 'SUCCESS'", trace))
            .isEqualTo(1);
        verifyNoInteractions(conversations, messages);
    }

    @Test
    void emergencyTriageBlocksPreviewAndCreateBeforeScheduleAccess() {
        DoctorSchedule schedule = schedule(2);
        String patient = patientId();
        String token = tokens.issue(patient, schedule.getId());
        String key = idempotencyKey();
        seedTriage(patient, true);
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

        statistics.clear();
        assertEmergencyCareRequired(() -> appointments.preview(patient, schedule.getId()));
        assertNoScheduleOrAppointmentActivity(statistics);

        statistics.clear();
        assertEmergencyCareRequired(() -> appointments.create(patient, token, key, traceId()));
        assertNoBookingWrites(statistics);

        assertThat(count("SELECT COUNT(*) FROM appointment WHERE patient_id = ?", patient)).isZero();
        assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(0, "OPEN"));
        assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE user_id = ? AND idempotency_key = ?",
            patient, key)).isZero();
        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE actor_id = ? AND result = 'FAILURE'", patient)).isEqualTo(1);
    }

    @Test
    void completedReplayReturnsStoredAppointmentAfterEmergencyTriageWithoutWrites() {
        DoctorSchedule schedule = schedule(1);
        String patient = patientId();
        String token = tokens.issue(patient, schedule.getId());
        String key = idempotencyKey();
        AppointmentView booked = appointments.create(patient, token, key, traceId());
        seedTriage(patient, true);
        clearInvocations(idempotencies);
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        AppointmentView replay = appointments.create(patient, token, key, traceId());

        assertThat(replay.id()).isEqualTo(booked.id());
        assertThat(replay.appointmentNo()).isEqualTo(booked.appointmentNo());
        assertThat(replay.patientId()).isEqualTo(patient);
        assertThat(replay.scheduleId()).isEqualTo(schedule.getId());
        assertThat(replay.startsAt()).isEqualTo(booked.startsAt());
        assertThat(replay.createdAt()).isEqualTo(booked.createdAt());
        assertThat(replay.status()).isEqualTo(AppointmentStatus.CONFIRMED);
        assertNoBookingWrites(statistics);
        assertThat(statistics.getEntityStatistics(AuditLog.class.getName()).getInsertCount()).isZero();
        assertThat(appointmentRepository.findById(booked.id()).orElseThrow().getStatus())
            .isEqualTo(AppointmentStatus.CONFIRMED);
        assertThat(scheduleState(schedule.getId())).isEqualTo(new ScheduleState(1, "FULL"));
        assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE user_id = ? AND status = 'COMPLETED'",
            patient)).isEqualTo(1);
    }

    @Test
    void completedReplayWithDifferentHashConflictsBeforeEmergencyTriage() {
        DoctorSchedule firstSchedule = schedule(1);
        DoctorSchedule secondSchedule = schedule(BOOKING_DATE, LocalTime.of(10, 0), 1);
        String patient = patientId();
        String firstToken = tokens.issue(patient, firstSchedule.getId());
        String secondToken = tokens.issue(patient, secondSchedule.getId());
        String key = idempotencyKey();
        AppointmentView booked = appointments.create(patient, firstToken, key, traceId());
        seedTriage(patient, true);
        clearInvocations(idempotencies);
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        assertThatThrownBy(() -> appointments.create(patient, secondToken, key, traceId()))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("幂等键内容不一致")
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));

        assertNoBookingWrites(statistics);
        assertThat(appointmentRepository.findById(booked.id()).orElseThrow().getScheduleId())
            .isEqualTo(firstSchedule.getId());
        assertThat(scheduleState(firstSchedule.getId())).isEqualTo(new ScheduleState(1, "FULL"));
        assertThat(scheduleState(secondSchedule.getId())).isEqualTo(new ScheduleState(0, "OPEN"));
        assertThat(count("SELECT COUNT(*) FROM idempotency_record WHERE user_id = ? AND status = 'COMPLETED'",
            patient)).isEqualTo(1);
    }

    private void assertNoScheduleOrAppointmentActivity(Statistics statistics) {
        var scheduleStatistics = statistics.getEntityStatistics(DoctorSchedule.class.getName());
        var appointmentStatistics = statistics.getEntityStatistics(Appointment.class.getName());
        assertThat(scheduleStatistics.getLoadCount()).isZero();
        assertThat(scheduleStatistics.getInsertCount()).isZero();
        assertThat(scheduleStatistics.getUpdateCount()).isZero();
        assertThat(appointmentStatistics.getInsertCount()).isZero();
        assertThat(appointmentStatistics.getUpdateCount()).isZero();
    }

    private void assertNoBookingWrites(Statistics statistics) {
        assertNoScheduleOrAppointmentActivity(statistics);
        var idempotencyStatistics = statistics.getEntityStatistics(IdempotencyRecord.class.getName());
        assertThat(idempotencyStatistics.getInsertCount()).isZero();
        assertThat(idempotencyStatistics.getUpdateCount()).isZero();
        verify(idempotencies, never()).insertIfAbsent(any(), any(), any());
        verify(idempotencies, never()).save(any());
    }

    private void forceConversationOutage() {
        DataAccessResourceFailureException outage =
            new DataAccessResourceFailureException("forced Mongo conversation repository outage");
        doThrow(outage).when(conversations).save(any(ConversationDocument.class));
        doThrow(outage).when(conversations).saveAll(anyIterable());
        doThrow(outage).when(messages).save(any(MessageDocument.class));
        doThrow(outage).when(messages).saveAll(anyIterable());
    }

    private void seedTriage(String patient, boolean emergency) {
        TriageResult result = new TriageResult(
            List.of(), emergency ? "EMERGENCY" : "ROUTINE", List.of(), List.of(),
            emergency ? 1.0 : 0.8, emergency);
        triageSessions.save(new TriageSessionDocument(
            patient, "synthetic-conversation-" + UUID.randomUUID(),
            "Booking Task 6 synthetic triage", result, "1.1", "offline-triage-model"));
    }

    private DoctorSchedule schedule(int capacity) {
        return schedule(BOOKING_DATE, START_TIME, capacity);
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

    private static void assertEmergencyCareRequired(Runnable action) {
        assertThatThrownBy(action::run)
            .isInstanceOf(AppointmentService.EmergencyCareRequiredException.class)
            .satisfies(exception -> assertThat(((ApiErrorCoded) exception).errorCode())
                .isEqualTo("EMERGENCY_CARE_REQUIRED"))
            .satisfies(exception -> assertThat(((AppointmentService.EmergencyCareRequiredException) exception)
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @MockitoBean
    private com.healbo.identity.CustomUserDetailsService accounts;

    private static CurrentUser currentPatient(String patientId) {
        return new CurrentUser(patientId, "synthetic-patient", "unused", Set.of("PATIENT"));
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

    private record ScheduleState(int bookedCount, String status) {}

    private static class ForcedMidTransactionFailure extends RuntimeException {
        private ForcedMidTransactionFailure() {
            super("forced failure after all booking writes");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClinicClock {
        @Bean
        @Primary
        Clock bookingTask6Clock() {
            return CLOCK;
        }
    }
}
