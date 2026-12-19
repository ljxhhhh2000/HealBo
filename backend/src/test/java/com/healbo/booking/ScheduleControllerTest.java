package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.common.ApiErrorWriter;
import com.healbo.config.SecurityConfig;
import com.healbo.config.TimeConfig;
import com.healbo.hospital.Doctor;
import com.healbo.hospital.DoctorRepository;
import com.healbo.identity.CustomUserDetailsService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@WebMvcTest(
    controllers = {ScheduleController.class, AdminScheduleController.class},
    properties = "healbo.booking.clinic-timezone=Asia/Shanghai"
)
@Import({SecurityConfig.class, TimeConfig.class, ApiErrorWriter.class})
@ResourceLock("java.util.TimeZone.default")
class ScheduleControllerTest {
    private static final String TRACE_HEADER = ApiErrorWriter.TRACE_HEADER;
    private static final String TRACE_VALUE = "schedule-duplicate-trace";
    private static final TimeZone ORIGINAL_DEFAULT_ZONE = TimeZone.getDefault();

    static {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @AfterAll
    static void restoreDefaultTimeZone() {
        TimeZone.setDefault(ORIGINAL_DEFAULT_ZONE);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private DoctorRepository doctors;

    @MockitoBean
    private DoctorScheduleRepository schedules;

    @MockitoBean
    private AppointmentService appointments;

    @MockitoBean
    private CustomUserDetailsService userDetailsService;

    @MockitoBean
    private AuditService audit;

    @MockitoSpyBean
    private Clock clock;

    @BeforeEach
    void fixClock() {
        when(clock.instant()).thenReturn(Instant.parse("2026-11-25T16:00:00Z"));
    }

    @Test
    void clinicClockDefaultsToAsiaShanghaiIndependentlyOfUtcServer() {
        new ApplicationContextRunner()
            .withUserConfiguration(TimeConfig.class)
            .run(context -> {
                assertThat(context).hasSingleBean(Clock.class);
                assertThat(context.getBean(Clock.class).getZone())
                    .isEqualTo(ZoneId.of("Asia/Shanghai"));
            });
    }

    @Test
    void clinicClockUsesConfiguredTimezoneIndependentlyOfUtcServer() {
        new ApplicationContextRunner()
            .withUserConfiguration(TimeConfig.class)
            .withPropertyValues("healbo.booking.clinic-timezone=America/New_York")
            .run(context -> assertThat(context.getBean(Clock.class).getZone())
                .isEqualTo(ZoneId.of("America/New_York")));
    }

    @Test
    void anonymousScheduleQueryIsUnauthorized() throws Exception {
        mvc.perform(get("/api/schedules")
                .param("doctorId", "7")
                .param("date", LocalDate.now(clock).plusDays(1).toString()))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void queryReturnsOnlyFutureOpenBookableSlotsForSelectedDoctor() throws Exception {
        LocalDate date = LocalDate.now(clock);
        DoctorSchedule available = schedule(30L, 7L, date, LocalTime.of(22, 0), 3);
        DoctorSchedule otherDoctor = schedule(31L, 8L, date, LocalTime.of(8, 0), 3);
        DoctorSchedule elapsed = schedule(32L, 7L, date, LocalTime.of(0, 0), 3);
        DoctorSchedule closed = schedule(33L, 7L, date, LocalTime.of(21, 0), 3);
        closed.close();
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor(7L, true)));
        when(schedules.findByWorkDateAndStatusOrderByStartTimeAsc(date, ScheduleStatus.OPEN))
            .thenReturn(List.of(otherDoctor, elapsed, available, closed));

        mvc.perform(get("/api/schedules").param("doctorId", "7").param("date", date.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(30))
            .andExpect(jsonPath("$[0].doctorId").value(7))
            .andExpect(jsonPath("$[0].workDate").value(date.toString()))
            .andExpect(jsonPath("$[0].startTime").value("22:00"))
            .andExpect(jsonPath("$[0].endTime").value("23:00"))
            .andExpect(jsonPath("$[0].capacity").value(3))
            .andExpect(jsonPath("$[0].bookedCount").value(0))
            .andExpect(jsonPath("$[0].status").value("OPEN"));
    }

    @ParameterizedTest
    @CsvSource({
        "2026-11-25T16:00:00Z",
        "2026-11-25T23:59:00Z"
    })
    @WithMockUser(roles = "PATIENT")
    void queryUsesClinicTodayAndExcludesElapsedSlotsThroughoutFirstEightClinicHours(
            String instant
    ) throws Exception {
        when(clock.instant()).thenReturn(Instant.parse(instant));
        LocalDate clinicToday = LocalDate.of(2026, 11, 26);
        DoctorSchedule previousDay = DoctorSchedule.open(
            7L, clinicToday.minusDays(1), LocalTime.of(23, 0), LocalTime.of(23, 59), 3);
        DoctorSchedule elapsedToday = schedule(31L, 7L, clinicToday, LocalTime.of(0, 0), 3);
        DoctorSchedule available = schedule(30L, 7L, clinicToday, LocalTime.of(8, 0), 3);
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor(7L, true)));
        when(schedules.findByWorkDateAndStatusOrderByStartTimeAsc(
                clinicToday, ScheduleStatus.OPEN))
            .thenReturn(List.of(previousDay, elapsedToday, available));

        mvc.perform(get("/api/schedules")
                .param("doctorId", "7").param("date", "2026-11-26"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(30))
            .andExpect(jsonPath("$[0].workDate").value("2026-11-26"))
            .andExpect(jsonPath("$[0].startTime").value("08:00"));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void pastDateQueryReturnsNoSlotsWithoutDatabaseLookups() throws Exception {
        mvc.perform(get("/api/schedules")
                .param("doctorId", "7")
                .param("date", LocalDate.now(clock).minusDays(1).toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));

        verifyNoInteractions(doctors, schedules);
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void scheduleQueryRejectsInactiveDoctor() throws Exception {
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor(7L, false)));

        mvc.perform(get("/api/schedules")
                .param("doctorId", "7")
                .param("date", LocalDate.now(clock).plusDays(1).toString()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        verifyNoInteractions(schedules);
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void scheduleQueryRequiresDoctorAndDateParameters() throws Exception {
        mvc.perform(get("/api/schedules"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.fieldErrors.doctorId").isNotEmpty());

        mvc.perform(get("/api/schedules").param("doctorId", "7"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.fieldErrors.date").isNotEmpty());
    }

    @Test
    void anonymousDepartmentScheduleQueryIsUnauthorized() throws Exception {
        mvc.perform(get("/api/schedules/by-department")
                .param("departmentId", "3")
                .param("date", LocalDate.now(clock).plusDays(1).toString()))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        verifyNoInteractions(appointments);
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void departmentScheduleQueryUsesBookableAppointmentService() throws Exception {
        LocalDate date = LocalDate.now(clock).plusDays(1);
        when(appointments.queryBookableSchedules(3L, date.toString()))
            .thenReturn(List.of(new ScheduleView(
                30L, 7L, date, LocalTime.of(9, 0), LocalTime.of(10, 0),
                2, 0, ScheduleStatus.OPEN)));

        mvc.perform(get("/api/schedules/by-department")
                .param("departmentId", "3")
                .param("date", date.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(30))
            .andExpect(jsonPath("$[0].doctorId").value(7));

        verify(appointments).queryBookableSchedules(3L, date.toString());
        verifyNoInteractions(doctors, schedules);
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void departmentScheduleQueryRequiresDepartmentAndDate() throws Exception {
        mvc.perform(get("/api/schedules/by-department"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        verifyNoInteractions(appointments);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCreatesScheduleAndReturnsCreatedView() throws Exception {
        LocalDate date = LocalDate.now(clock).plusDays(1);
        when(doctors.lockForScheduling(7L)).thenReturn(Optional.of(doctor(7L, true)));
        when(schedules.save(any(DoctorSchedule.class))).thenAnswer(invocation -> {
            DoctorSchedule schedule = invocation.getArgument(0);
            ReflectionTestUtils.setField(schedule, "id", 40L);
            return schedule;
        });

        mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(7L, date, "09:00", "10:00", 4)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(40))
            .andExpect(jsonPath("$.doctorId").value(7))
            .andExpect(jsonPath("$.workDate").value(date.toString()))
            .andExpect(jsonPath("$.startTime").value("09:00"))
            .andExpect(jsonPath("$.endTime").value("10:00"))
            .andExpect(jsonPath("$.capacity").value(4))
            .andExpect(jsonPath("$.bookedCount").value(0))
            .andExpect(jsonPath("$.status").value("OPEN"));
    }

    @ParameterizedTest
    @CsvSource({
        "2026-11-25T16:00:00Z",
        "2026-11-25T23:59:00Z"
    })
    @WithMockUser(roles = "ADMIN")
    void adminCreatesClinicTodayThroughoutFirstEightClinicHours(String instant) throws Exception {
        when(clock.instant()).thenReturn(Instant.parse(instant));
        when(doctors.lockForScheduling(7L)).thenReturn(Optional.of(doctor(7L, true)));
        when(schedules.save(any(DoctorSchedule.class))).thenAnswer(invocation -> {
            DoctorSchedule schedule = invocation.getArgument(0);
            ReflectionTestUtils.setField(schedule, "id", 40L);
            return schedule;
        });

        mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(7L, LocalDate.of(2026, 11, 26), "09:00", "10:00", 4)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.workDate").value("2026-11-26"))
            .andExpect(jsonPath("$.capacity").value(4));
    }

    @ParameterizedTest
    @CsvSource({
        "2026-11-25T16:00:00Z",
        "2026-11-25T23:59:00Z"
    })
    @WithMockUser(roles = "ADMIN")
    void createRejectsUtcTodayWhenItIsThePreviousClinicDay(String instant) throws Exception {
        when(clock.instant()).thenReturn(Instant.parse(instant));
        when(doctors.lockForScheduling(7L)).thenReturn(Optional.of(doctor(7L, true)));

        mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(7L, LocalDate.of(2026, 11, 25), "09:00", "10:00", 4)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("Date must be today or later"));

        verify(schedules, never()).save(any(DoctorSchedule.class));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotCreateSchedule() throws Exception {
        mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(
                    7L, LocalDate.now(clock).plusDays(1), "09:00", "10:00", 4)))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(schedules);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void createRejectsMissingDoctor() throws Exception {
        when(doctors.lockForScheduling(404L)).thenReturn(Optional.empty());

        mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(
                    404L, LocalDate.now(clock).plusDays(1), "09:00", "10:00", 4)))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"))
            .andExpect(jsonPath("$.message").value("Doctor not found"));

        verify(schedules, never()).save(any(DoctorSchedule.class));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void createRejectsInactiveDoctor() throws Exception {
        when(doctors.lockForScheduling(7L)).thenReturn(Optional.of(doctor(7L, false)));

        mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(
                    7L, LocalDate.now(clock).plusDays(1), "09:00", "10:00", 4)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
            .andExpect(jsonPath("$.message").value("Doctor is not active"));

        verify(schedules, never()).save(any(DoctorSchedule.class));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void createRejectsPastDateAndNonIncreasingTimeRange() throws Exception {
        when(doctors.lockForScheduling(7L)).thenReturn(Optional.of(doctor(7L, true)));

        mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(7L, LocalDate.now(clock).minusDays(1), "09:00", "10:00", 4)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("Date must be today or later"));

        mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(7L, LocalDate.now(clock).plusDays(1), "10:00", "09:00", 4)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("endTime must be after startTime"));

        verify(schedules, never()).save(any(DoctorSchedule.class));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void createRejectsNonPositiveCapacityWithFieldError() throws Exception {
        mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(7L, LocalDate.now(clock).plusDays(1), "09:00", "10:00", 0)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.fieldErrors.capacity").isNotEmpty());

        verifyNoInteractions(doctors, schedules);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void duplicateScheduleReturnsStableConflictError() throws Exception {
        LocalDate date = LocalDate.now(clock).plusDays(1);
        when(doctors.lockForScheduling(7L)).thenReturn(Optional.of(doctor(7L, true)));
        when(schedules.existsByDoctorIdAndWorkDateAndStartTime(
            7L, date, LocalTime.of(9, 0))).thenReturn(true);

        MvcResult result = mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .header(TRACE_HEADER, TRACE_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(7L, date, "09:00", "10:00", 4)))
            .andExpect(status().isConflict())
            .andReturn();

        JsonNode error = assertApiError(result, 409, "DUPLICATE_RESOURCE");
        assertThat(error.path("message").asText())
            .isEqualTo("Schedule already exists for this doctor at the selected start time");
        assertThat(error.path("traceId").asText()).isEqualTo(TRACE_VALUE);
        verify(schedules, never()).save(any(DoctorSchedule.class));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void duplicateInsertRaceReturnsConflict() throws Exception {
        LocalDate date = LocalDate.now(clock).plusDays(1);
        when(doctors.lockForScheduling(7L)).thenReturn(Optional.of(doctor(7L, true)));
        when(schedules.save(any(DoctorSchedule.class)))
            .thenThrow(new DataIntegrityViolationException("uk_schedule_doctor_start"));

        mvc.perform(post("/api/admin/schedules")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(7L, date, "09:00", "10:00", 4)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminClosesScheduleWithoutChangingBookedCount() throws Exception {
        LocalDate date = LocalDate.now(clock).plusDays(1);
        DoctorSchedule schedule = schedule(30L, 7L, date, LocalTime.of(9, 0), 3);
        schedule.incrementBookedCount();
        when(schedules.lockById(30L)).thenReturn(Optional.of(schedule));

        mvc.perform(post("/api/admin/schedules/30/close").with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(30))
            .andExpect(jsonPath("$.status").value("CLOSED"))
            .andExpect(jsonPath("$.bookedCount").value(1));

        assertThat(schedule.getStatus()).isEqualTo(ScheduleStatus.CLOSED);
        assertThat(schedule.getBookedCount()).isEqualTo(1);
        verify(audit).currentSuccess(org.mockito.ArgumentMatchers.eq("SCHEDULE_CLOSE"),
            org.mockito.ArgumentMatchers.eq("SCHEDULE"), org.mockito.ArgumentMatchers.eq("30"),
            any(AuditDetails.class));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void closingMissingScheduleReturnsNotFound() throws Exception {
        when(schedules.lockById(404L)).thenReturn(Optional.empty());

        mvc.perform(post("/api/admin/schedules/404/close").with(csrf()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotCloseSchedule() throws Exception {
        mvc.perform(post("/api/admin/schedules/30/close").with(csrf()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(schedules);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminListsAllScheduleStatusesForDoctorAndDate() throws Exception {
        LocalDate date = LocalDate.now(clock).plusDays(1);
        DoctorSchedule open = schedule(30L, 7L, date, LocalTime.of(9, 0), 2);
        DoctorSchedule full = schedule(31L, 7L, date, LocalTime.of(10, 0), 1);
        full.incrementBookedCount();
        DoctorSchedule closed = schedule(32L, 7L, date, LocalTime.of(11, 0), 2);
        closed.close();
        when(doctors.findById(7L)).thenReturn(Optional.of(doctor(7L, true)));
        when(schedules.findByDoctorIdAndWorkDateOrderByStartTimeAsc(7L, date))
            .thenReturn(List.of(open, full, closed));

        mvc.perform(get("/api/admin/schedules")
                .param("doctorId", "7").param("date", date.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(3))
            .andExpect(jsonPath("$[0].status").value("OPEN"))
            .andExpect(jsonPath("$[1].status").value("FULL"))
            .andExpect(jsonPath("$[1].bookedCount").value(1))
            .andExpect(jsonPath("$[2].status").value("CLOSED"));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotListAdminSchedules() throws Exception {
        mvc.perform(get("/api/admin/schedules")
                .param("doctorId", "7")
                .param("date", LocalDate.now(clock).plusDays(1).toString()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    private Doctor doctor(Long id, boolean active) {
        Doctor doctor = new Doctor(1L, "合成医生", "主治医师", "内科");
        ReflectionTestUtils.setField(doctor, "id", id);
        ReflectionTestUtils.setField(doctor, "active", active);
        return doctor;
    }

    private DoctorSchedule schedule(
            Long id, Long doctorId, LocalDate date, LocalTime startTime, int capacity
    ) {
        DoctorSchedule schedule = DoctorSchedule.open(
            doctorId, date, startTime, startTime.plusHours(1), capacity);
        ReflectionTestUtils.setField(schedule, "id", id);
        return schedule;
    }

    private String requestBody(
            Long doctorId, LocalDate date, String startTime, String endTime, int capacity
    ) {
        return objectMapper.createObjectNode()
            .put("doctorId", doctorId)
            .put("workDate", date.toString())
            .put("startTime", startTime)
            .put("endTime", endTime)
            .put("capacity", capacity)
            .toString();
    }

    private JsonNode assertApiError(MvcResult result, int expectedStatus, String expectedCode)
            throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        JsonNode error = objectMapper.readTree(response.getContentAsString());
        assertThat(error.fieldNames()).toIterable()
            .containsExactlyInAnyOrder("code", "message", "traceId", "timestamp");
        assertThat(error.path("code").asText()).isEqualTo(expectedCode);
        assertThat(response.getHeader(TRACE_HEADER)).isEqualTo(error.path("traceId").asText());
        return error;
    }
}
