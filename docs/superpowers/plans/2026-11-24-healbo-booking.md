# Healbo Booking Closed-Loop Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Complete the local appointment closed loop with schedule administration, slot queries, preview tokens, transactional booking, idempotency, cancellation, “My Appointments,” AI tool integration, concurrency protection, and browser E2E coverage.

**Architecture:** All appointment writes occur in MySQL transactions. A pessimistic row lock protects schedule capacity, a unique idempotency record protects retries, and a unique active-booking key prevents duplicate confirmed appointments. MongoDB conversation updates happen only after the MySQL transaction commits.

**Tech Stack:** Java 21, Spring Boot 3.5.0, Spring Data JPA, MySQL 8.4, Spring Security, LangChain4j tools, Vue 3.5.13, Element Plus 2.8.8, Playwright 1.49.1, Testcontainers.

**Spec:** `docs/superpowers/specs/2026-11-24-healbo-design.md`

**Depends on:** `docs/superpowers/plans/2026-11-24-healbo-foundation.md` and `docs/superpowers/plans/2026-11-24-healbo-ai.md`

## Global Constraints

- All foundation and AI plan constraints apply.
- Local MySQL is the only source of truth for schedules and appointments.
- No payment, insurance, real-name verification, or external HIS integration.
- No `PENDING` appointment state and no slot pre-reservation.
- The preview token is valid for 10 minutes and bound to the patient and schedule.
- LLM tools cannot invent a preview token or bypass patient confirmation.
- Appointment and cancellation writes require an `Idempotency-Key`.
- Patients can access only their own appointments.
- Cancellation is allowed only before the schedule start time.
- Conversation-message failures never roll back a committed appointment.

## File Structure Additions

```text
backend/src/main/java/com/healbo/booking/
├─ ScheduleStatus.java
├─ AppointmentStatus.java
├─ DoctorSchedule.java
├─ DoctorScheduleRepository.java
├─ ScheduleController.java
├─ AdminScheduleController.java
├─ ScheduleView.java
├─ CreateScheduleRequest.java
├─ PreviewTokenService.java
├─ PreviewTokenPayload.java
├─ Appointment.java
├─ AppointmentRepository.java
├─ IdempotencyRecord.java
├─ IdempotencyRepository.java
├─ AuditLog.java
├─ AuditLogRepository.java
├─ AdminAuditController.java
├─ AppointmentPreview.java
├─ CreateAppointmentRequest.java
├─ AppointmentView.java
├─ AppointmentService.java
├─ BookingSafetyService.java
├─ AppointmentController.java
└─ AppointmentTools.java

backend/src/main/java/com/healbo/common/
├─ HashUtils.java
└─ JsonUtils.java

backend/src/main/resources/db/migration/
├─ V3__doctor_schedule.sql
└─ V4__appointment_idempotency_audit.sql

backend/src/test/java/com/healbo/booking/
├─ DoctorScheduleTest.java
├─ PreviewTokenServiceTest.java
├─ AppointmentServiceTest.java
├─ AppointmentConcurrencyIT.java
├─ AppointmentOwnershipTest.java
└─ CancellationIdempotencyTest.java

frontend/src/
├─ api/booking.ts
├─ types/booking.ts
├─ components/booking/
│  ├─ SchedulePicker.vue
│  ├─ AppointmentDraft.vue
│  └─ AppointmentStatusBadge.vue
├─ views/AppointmentsView.vue
└─ tests/e2e/
   ├─ booking.spec.ts
   └─ fixtures.ts
```

---

### Task 1: Add schedule schema, query APIs, and administration

**Files:**
- Create: `backend/src/main/resources/db/migration/V3__doctor_schedule.sql`
- Create: `backend/src/main/java/com/healbo/booking/ScheduleStatus.java`
- Create: `backend/src/main/java/com/healbo/booking/DoctorSchedule.java`
- Create: `backend/src/main/java/com/healbo/booking/DoctorScheduleRepository.java`
- Create: `backend/src/main/java/com/healbo/booking/ScheduleView.java`
- Create: `backend/src/main/java/com/healbo/booking/CreateScheduleRequest.java`
- Create: `backend/src/main/java/com/healbo/booking/ScheduleController.java`
- Create: `backend/src/main/java/com/healbo/booking/AdminScheduleController.java`
- Create: `frontend/src/views/admin/SchedulesView.vue`
- Test: `backend/src/test/java/com/healbo/booking/DoctorScheduleTest.java`

**Interfaces:**
- Consumes: `DoctorRepository`, `CurrentUser`.
- Produces: schedule CRUD-create and query APIs plus `lockById(Long)` for later transactions.

- [ ] **Step 1: Write the failing schedule test**

```java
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
}
```

- [ ] **Step 2: Run the test and verify failure**

```bash
cd backend && ./mvnw test -Dtest=DoctorScheduleTest
```

Expected: schedule classes are missing.

- [ ] **Step 3: Add the migration**

```sql
CREATE TABLE doctor_schedule (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  doctor_id BIGINT NOT NULL,
  work_date DATE NOT NULL,
  start_time TIME NOT NULL,
  end_time TIME NOT NULL,
  capacity INT NOT NULL,
  booked_count INT NOT NULL DEFAULT 0,
  status VARCHAR(20) NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_schedule_doctor FOREIGN KEY (doctor_id) REFERENCES doctor(id),
  CONSTRAINT uk_schedule_doctor_start UNIQUE (doctor_id, work_date, start_time),
  CONSTRAINT chk_schedule_capacity CHECK (capacity > 0),
  CONSTRAINT chk_schedule_booked_count CHECK (booked_count >= 0 AND booked_count <= capacity),
  CONSTRAINT chk_schedule_time CHECK (end_time > start_time)
);

CREATE INDEX idx_schedule_date_status ON doctor_schedule(work_date, status);
```

- [ ] **Step 4: Implement entity and repository**

`DoctorSchedule` uses `@Version` on `version`, `@Enumerated(EnumType.STRING)` on `status`, and domain methods:

- `isBookable(LocalDateTime now)`.
- `incrementBookedCount()`.
- `decrementBookedCount()`.
- `close()`.
- static `open(Long doctorId, LocalDate workDate, LocalTime startTime, LocalTime endTime, int capacity)` used by admin code and integration tests.

Repository methods:

```java
List<DoctorSchedule> findByWorkDateAndStatusOrderByStartTimeAsc(LocalDate date, ScheduleStatus status);

@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select s from DoctorSchedule s where s.id = :id")
Optional<DoctorSchedule> lockById(@Param("id") Long id);
```

- [ ] **Step 5: Implement query and admin controllers**

`GET /api/schedules?doctorId=...&date=...` returns only `OPEN` schedules for active doctors and future dates.

`POST /api/admin/schedules` accepts `CreateScheduleRequest` and requires `ROLE_ADMIN`. Validate:

- doctor exists and is active.
- date is today or later.
- end time is after start time.
- capacity is positive.
- duplicate doctor/date/start-time returns 409.

- [ ] **Step 6: Build the admin schedule page**

`SchedulesView.vue` uses Element Plus date/time inputs and a doctor selector. It must display capacity, booked count, status, and validation errors.

- [ ] **Step 7: Run tests and build**

```bash
./mvnw test -Dtest=DoctorScheduleTest
cd ../frontend && npm test && npm run build
```

Expected: PASS.

- [ ] **Step 8: Commit**

```bash
git add backend/src/main/resources/db/migration/V3__doctor_schedule.sql backend/src/main/java/com/healbo/booking frontend/src/views/admin/SchedulesView.vue
git commit -m "feat: add doctor schedules and slot queries"
```

---

### Task 2: Add appointment schema, audit, idempotency, and preview tokens

**Files:**
- Create: `backend/src/main/resources/db/migration/V4__appointment_idempotency_audit.sql`
- Create: `backend/src/main/java/com/healbo/booking/AppointmentStatus.java`
- Create: `backend/src/main/java/com/healbo/booking/Appointment.java`
- Create: `backend/src/main/java/com/healbo/booking/AppointmentRepository.java`
- Create: `backend/src/main/java/com/healbo/booking/IdempotencyRecord.java`
- Create: `backend/src/main/java/com/healbo/booking/IdempotencyRepository.java`
- Create: `backend/src/main/java/com/healbo/booking/AuditLog.java`
- Create: `backend/src/main/java/com/healbo/booking/AuditLogRepository.java`
- Create: `backend/src/main/java/com/healbo/booking/AdminAuditController.java`
- Create: `backend/src/main/java/com/healbo/booking/PreviewTokenService.java`
- Create: `backend/src/main/java/com/healbo/booking/PreviewTokenPayload.java`
- Create: `backend/src/main/java/com/healbo/booking/AppointmentPreview.java`
- Test: `backend/src/test/java/com/healbo/booking/PreviewTokenServiceTest.java`
- Test: `backend/src/test/java/com/healbo/booking/AdminAuditControllerTest.java`

**Interfaces:**
- Consumes: HMAC-SHA256 secret, `CurrentUser`, schedule repository.
- Produces: `issue(String patientId, Long scheduleId)`, `parse(String token): PreviewTokenPayload`, and `AppointmentPreview` API views.

- [ ] **Step 1: Write the failing preview-token test**

```java
package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class PreviewTokenServiceTest {
    private final PreviewTokenService service = new PreviewTokenService(
        "test-secret",
        Clock.fixed(Instant.parse("2026-11-24T10:00:00Z"), ZoneOffset.UTC)
    );

    @Test
    void roundTripsPatientAndSchedule() {
        String token = service.issue("patient-1", 42L);
        var preview = service.parse(token);
        assertThat(preview.patientId()).isEqualTo("patient-1");
        assertThat(preview.scheduleId()).isEqualTo(42L);
    }

    @Test
    void rejectsTamperedToken() {
        String token = service.issue("patient-1", 42L);
        assertThatThrownBy(() -> service.parse(token + "x"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("签名");
    }

    @Test
    void rejectsExpiredToken() {
        String token = service.issue("patient-1", 42L);
        PreviewTokenService later = new PreviewTokenService(
            "test-secret",
            Clock.fixed(Instant.parse("2026-11-24T10:11:00Z"), ZoneOffset.UTC)
        );
        assertThatThrownBy(() -> later.parse(token))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("过期");
    }
}
```

- [ ] **Step 2: Run the test and verify failure**

```bash
cd backend && ./mvnw test -Dtest=PreviewTokenServiceTest,AdminAuditControllerTest
```

Expected: token service is missing.

- [ ] **Step 3: Add appointment migration**

```sql
CREATE TABLE appointment (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  appointment_no VARCHAR(40) NOT NULL,
  patient_id VARCHAR(100) NOT NULL,
  schedule_id BIGINT NOT NULL,
  status VARCHAR(20) NOT NULL,
  active_booking_key VARCHAR(200),
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  cancelled_at TIMESTAMP NULL,
  version BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT uk_appointment_no UNIQUE (appointment_no),
  CONSTRAINT uk_active_booking UNIQUE (active_booking_key),
  CONSTRAINT fk_appointment_schedule FOREIGN KEY (schedule_id) REFERENCES doctor_schedule(id)
);

CREATE INDEX idx_appointment_patient ON appointment(patient_id, created_at);

CREATE TABLE idempotency_record (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id VARCHAR(100) NOT NULL,
  idempotency_key VARCHAR(100) NOT NULL,
  request_hash CHAR(64) NOT NULL,
  status VARCHAR(20) NOT NULL,
  appointment_id BIGINT NULL,
  response_json JSON NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uk_idempotency_user_key UNIQUE (user_id, idempotency_key),
  CONSTRAINT fk_idempotency_appointment FOREIGN KEY (appointment_id) REFERENCES appointment(id)
);

CREATE TABLE audit_log (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  trace_id VARCHAR(100) NOT NULL,
  actor_id VARCHAR(100) NOT NULL,
  action VARCHAR(100) NOT NULL,
  target_type VARCHAR(50) NOT NULL,
  target_id VARCHAR(100) NOT NULL,
  result VARCHAR(20) NOT NULL,
  detail_json JSON NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_audit_created_at ON audit_log(created_at);
```

- [ ] **Step 4: Implement appointment and idempotency repositories**

`AppointmentRepository` methods:

```java
List<Appointment> findByPatientIdOrderByCreatedAtDesc(String patientId);
Optional<Appointment> findByIdAndPatientId(Long id, String patientId);
Optional<Appointment> findByActiveBookingKey(String activeBookingKey);
```

`activeBookingKey` is `patientId + ":" + scheduleId` while `CONFIRMED`, and `null` after cancellation. MySQL permits multiple null values in a unique index.

`IdempotencyRepository` methods:

```java
Optional<IdempotencyRecord> findByUserIdAndIdempotencyKey(String userId, String key);

@Modifying
@Query(value = "INSERT IGNORE INTO idempotency_record " +
    "(user_id, idempotency_key, request_hash, status, created_at, updated_at) " +
    "VALUES (:userId, :key, :hash, 'PROCESSING', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
    nativeQuery = true)
int insertIfAbsent(@Param("userId") String userId,
                   @Param("key") String key,
                   @Param("hash") String hash);
```

`AdminAuditController` exposes `GET /api/admin/audit?action=&from=&to=` and returns the latest 200 matching audit records ordered by creation time. It requires `ROLE_ADMIN` and never returns password hashes or raw model prompts. `AdminAuditControllerTest` asserts patient access returns 403.

- [ ] **Step 5: Implement preview tokens**

Define the internal payload and API view separately:

```java
public record PreviewTokenPayload(
    String patientId,
    Long scheduleId,
    Instant expiresAt
) {}

public record AppointmentPreview(
    Long scheduleId,
    ScheduleView schedule,
    String patientId,
    String previewToken,
    Instant expiresAt
) {}
```

Use URL-safe Base64 JSON containing `patientId`, `scheduleId`, and `expiresAtEpochSecond`, followed by a URL-safe HMAC-SHA256 signature. Compare signatures with `MessageDigest.isEqual`. Reject malformed, tampered, expired, or wrong-patient tokens.

Configuration:

```yaml
healbo:
  booking:
    preview-secret: ${BOOKING_PREVIEW_SECRET:local-preview-secret-change-me}
    preview-ttl-seconds: 600
```

- [ ] **Step 6: Run token tests**

```bash
./mvnw test -Dtest=PreviewTokenServiceTest,AdminAuditControllerTest
```

Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/resources/db/migration/V4__appointment_idempotency_audit.sql backend/src/main/java/com/healbo/booking backend/src/test/java/com/healbo/booking/PreviewTokenServiceTest.java
git commit -m "feat: add appointment idempotency audit and preview tokens"
```

---

### Task 3: Implement transactional appointment creation

**Files:**
- Create: `backend/src/main/java/com/healbo/booking/CreateAppointmentRequest.java`
- Create: `backend/src/main/java/com/healbo/booking/AppointmentView.java`
- Create: `backend/src/main/java/com/healbo/booking/AppointmentService.java`
- Create: `backend/src/main/java/com/healbo/booking/BookingSafetyService.java`
- Create: `backend/src/main/java/com/healbo/booking/AppointmentController.java`
- Create: `backend/src/main/java/com/healbo/common/HashUtils.java`
- Create: `backend/src/main/java/com/healbo/common/JsonUtils.java`
- Test: `backend/src/test/java/com/healbo/booking/AppointmentServiceTest.java`
- Test: `backend/src/test/java/com/healbo/common/HashJsonUtilsTest.java`
- Test: `backend/src/test/java/com/healbo/booking/BookingSafetyServiceTest.java`

**Interfaces:**
- Consumes: `PreviewTokenService`, `DoctorScheduleRepository`, `AppointmentRepository`, `IdempotencyRepository`, `AuditLogRepository`.
- Produces: `create(String patientId, String previewToken, String idempotencyKey, String traceId)`, `preview(String patientId, Long scheduleId)`, and `queryBookableSchedules(Long departmentId, String date)`.

- [ ] **Step 1: Write the failing service test**

```java
package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AppointmentServiceTest {
    @Test
    void rejectsFullSchedule() {
        PreviewTokenService tokens = mock(PreviewTokenService.class);
        DoctorScheduleRepository schedules = mock(DoctorScheduleRepository.class);
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
        AuditLogRepository audit = mock(AuditLogRepository.class);
        DoctorSchedule schedule = mock(DoctorSchedule.class);
        when(tokens.parse("token")).thenReturn(new PreviewTokenPayload("p1", 1L, java.time.Instant.parse("2026-11-24T10:10:00Z")));
        when(schedules.lockById(1L)).thenReturn(Optional.of(schedule));
        when(schedule.isBookable(any())).thenReturn(false);

        AppointmentService service = new AppointmentService(
            tokens, schedules, appointments, idempotency, audit,
            mock(BookingSafetyService.class), java.time.Clock.systemUTC()
        );

        assertThatThrownBy(() -> service.create("p1", "token", "key-1", "trace-1"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
            .hasMessageContaining("号源");
        verify(appointments, never()).save(any());
    }

    @Test
    void rejectsTokenForAnotherPatient() {
        PreviewTokenService tokens = mock(PreviewTokenService.class);
        when(tokens.parse("token")).thenReturn(new PreviewTokenPayload("other", 1L, java.time.Instant.parse("2026-11-24T10:10:00Z")));
        AppointmentService service = new AppointmentService(
            tokens, mock(DoctorScheduleRepository.class), mock(AppointmentRepository.class),
            mock(IdempotencyRepository.class), mock(AuditLogRepository.class),
            mock(BookingSafetyService.class), java.time.Clock.systemUTC()
        );

        assertThatThrownBy(() -> service.create("p1", "token", "key-1", "trace-1"))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
}
```

- [ ] **Step 2: Run the test and verify failure**

```bash
cd backend && ./mvnw test -Dtest=AppointmentServiceTest,HashJsonUtilsTest,BookingSafetyServiceTest
```

Expected: service is missing.

- [ ] **Step 3: Implement booking safety gate and preview**

`BookingSafetyService.isEmergencyBlocked(String patientId)` reads the latest `TriageSessionDocument` for the patient and returns true when `requiresEmergencyCare` is true. If no triage session exists, booking is allowed.

`preview(patientId, scheduleId)` first calls the safety gate and returns 409 with code `EMERGENCY_CARE_REQUIRED` when blocked. It then loads the schedule, verifies it is active and bookable, and returns:

- schedule details.
- patient ID.
- preview token.
- expiration time.

It must not lock or increment the schedule.

- [ ] **Step 4: Implement creation transaction**

```java
@Transactional
public AppointmentView create(
        String patientId,
        String previewToken,
        String idempotencyKey,
        String traceId
) {
    String requestHash = HashUtils.sha256(patientId + ":" + previewToken);
    idempotencyRepository.insertIfAbsent(patientId, idempotencyKey, requestHash);
    IdempotencyRecord record = idempotencyRepository
        .findByUserIdAndIdempotencyKey(patientId, idempotencyKey)
        .orElseThrow();

    if (!record.getRequestHash().equals(requestHash)) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "幂等键内容不一致");
    }
    if (record.getStatus().equals("COMPLETED")) {
        return JsonUtils.read(record.getResponseJson(), AppointmentView.class);
    }
    if (bookingSafetyService.isEmergencyBlocked(patientId)) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "请先线下急诊就医");
    }

    PreviewTokenPayload preview = previewTokenService.parse(previewToken);
    if (!preview.patientId().equals(patientId)) {
        throw new AccessDeniedException("预览令牌不属于当前患者");
    }

    DoctorSchedule schedule = doctorScheduleRepository.lockById(preview.scheduleId())
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "排班不存在"));

    if (!schedule.isBookable(LocalDateTime.now(clock))) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "号源已满或排班不可预约");
    }

    String activeKey = patientId + ":" + schedule.getId();
    if (appointmentRepository.findByActiveBookingKey(activeKey).isPresent()) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "已存在有效预约");
    }

    Appointment appointment = Appointment.confirmed(
        patientId, schedule, activeKey
    );
    appointmentRepository.saveAndFlush(appointment);
    schedule.incrementBookedCount();
    doctorScheduleRepository.saveAndFlush(schedule);

    AppointmentView view = AppointmentView.from(appointment, schedule);
    record.complete(appointment.getId(), JsonUtils.write(view));
    idempotencyRepository.save(record);
    auditLogRepository.save(AuditLog.success(
        traceId, patientId, "APPOINTMENT_CREATE", "APPOINTMENT",
        appointment.getId().toString(), view
    ));
    return view;
}
```

Create the shared utilities used by the transaction:

```java
public final class HashUtils {
    private HashUtils() {}

    public static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
```

```java
public final class JsonUtils {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private JsonUtils() {}

    public static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public static <T> T read(String json, Class<T> type) {
        try {
            return MAPPER.readValue(json, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
```

`HashJsonUtilsTest` asserts a known SHA-256 value and an `AppointmentView` JSON round trip. `appointmentNo` uses `HB` + UTC date + UUID prefix and is unique.

- [ ] **Step 5: Implement controller**

```java
public record CreateAppointmentRequest(@NotBlank String previewToken) {}
```

- `POST /api/appointments/preview` with `scheduleId`.
- `POST /api/me/appointments` with `CreateAppointmentRequest` and required `Idempotency-Key` header.
- Both endpoints require `PATIENT` or `ADMIN`; patient ID always comes from `CurrentUser`.

- [ ] **Step 6: Run service tests**

```bash
./mvnw test -Dtest=AppointmentServiceTest,HashJsonUtilsTest,BookingSafetyServiceTest
```

Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/healbo/booking backend/src/main/java/com/healbo/common backend/src/test/java/com/healbo/booking/AppointmentServiceTest.java backend/src/test/java/com/healbo/booking/BookingSafetyServiceTest.java backend/src/test/java/com/healbo/common/HashJsonUtilsTest.java
git commit -m "feat: add transactional appointment creation"
```

---

### Task 4: Implement cancellation and “My Appointments”

**Files:**
- Create: `backend/src/main/java/com/healbo/booking/CancellationService.java`
- Modify: `backend/src/main/java/com/healbo/booking/AppointmentController.java`
- Create: `frontend/src/api/booking.ts`
- Create: `frontend/src/types/booking.ts`
- Create: `frontend/src/views/AppointmentsView.vue`
- Create: `frontend/src/views/admin/AuditLogView.vue`
- Create: `frontend/src/components/booking/AppointmentStatusBadge.vue`
- Test: `backend/src/test/java/com/healbo/booking/CancellationIdempotencyTest.java`
- Test: `backend/src/test/java/com/healbo/booking/AppointmentOwnershipTest.java`

**Interfaces:**
- Consumes: appointment and schedule repositories, idempotency repository, audit repository.
- Produces: list/detail/cancel APIs and the patient appointments page.

- [ ] **Step 1: Write the failing ownership test**

```java
package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class AppointmentOwnershipTest {
    @Test
    void rejectsAnotherPatientsAppointment() {
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        Appointment appointment = mock(Appointment.class);
        when(appointments.findByIdAndPatientId(1L, "patient-current"))
            .thenReturn(Optional.empty());

        CancellationService service = new CancellationService(
            appointments, mock(DoctorScheduleRepository.class),
            mock(IdempotencyRepository.class), mock(AuditLogRepository.class),
            java.time.Clock.systemUTC()
        );

        assertThatThrownBy(() -> service.cancel(
            "patient-current", 1L, "key-1", "trace-1"
        )).isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
          .hasMessageContaining("不存在");
    }
}
```

- [ ] **Step 2: Run the test and verify failure**

```bash
cd backend && ./mvnw test -Dtest=AppointmentOwnershipTest
```

Expected: cancellation service is missing.

- [ ] **Step 3: Implement cancellation transaction**

`CancellationService.cancel` must:

1. Insert/read the idempotency record using the same rules as creation.
2. Load the appointment by ID and current patient.
3. Return the existing result if idempotency is complete.
4. If already `CANCELLED`, return the current view without releasing capacity again.
5. Lock the schedule row.
6. Reject cancellation when `now >= schedule.startDateTime`.
7. Set appointment status to `CANCELLED`, clear `activeBookingKey`, set `cancelledAt`.
8. Decrement `bookedCount`.
9. Complete idempotency and write audit in the same transaction.

- [ ] **Step 4: Implement list and detail endpoints**

- `GET /api/me/appointments` returns only the current patient's appointments.
- `GET /api/me/appointments/{id}` uses `findByIdAndPatientId`.
- `POST /api/me/appointments/{id}/cancel` requires `Idempotency-Key`.
- Past appointments are read-only.

- [ ] **Step 5: Build the appointments page**

`AppointmentsView.vue` must:

- Show upcoming, historical, and cancelled sections.
- Display doctor, department, date, time, appointment number, and status.
- Require a confirmation dialog before cancellation.
- Show backend conflict messages without losing the current list.
- Refresh after successful cancellation.

`AuditLogView.vue` is an admin-only page that filters audit records by action and date range and displays trace IDs without raw prompts or secrets.

- [ ] **Step 6: Run tests and frontend build**

```bash
./mvnw test -Dtest=CancellationIdempotencyTest,AppointmentOwnershipTest
cd ../frontend && npm test && npm run build
```

Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/healbo/booking backend/src/test/java/com/healbo/booking frontend/src/api/booking.ts frontend/src/types/booking.ts frontend/src/views/AppointmentsView.vue frontend/src/views/admin/AuditLogView.vue frontend/src/components/booking
git commit -m "feat: add cancellation and my appointments"
```

---

### Task 5: Integrate booking tools with the AI workspace

**Files:**
- Create: `backend/src/main/java/com/healbo/booking/AppointmentTools.java`
- Modify: `backend/src/main/java/com/healbo/conversation/ChatService.java`
- Create: `frontend/src/components/booking/SchedulePicker.vue`
- Create: `frontend/src/components/booking/AppointmentDraft.vue`
- Modify: `frontend/src/views/ChatWorkspaceView.vue`
- Test: `backend/src/test/java/com/healbo/booking/AppointmentToolsTest.java`

**Interfaces:**
- Consumes: `AppointmentService`, `ScheduleController` service methods, `SecurityContextHolder`.
- Produces: LangChain4j `@Tool` methods and the right-side schedule/draft panel.

- [ ] **Step 1: Write the failing tool safety test**

```java
package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class AppointmentToolsTest {
    @Test
    void writeToolRejectsMissingPreviewToken() {
        AppointmentService service = mock(AppointmentService.class);
        AppointmentTools tools = new AppointmentTools(service);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken("patient-1", null, java.util.List.of())
        );

        assertThatThrownBy(() -> tools.submitConfirmedAppointment("", "key-1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("确认");
        verifyNoInteractions(service);
    }
}
```

- [ ] **Step 2: Run the test and verify failure**

```bash
cd backend && ./mvnw test -Dtest=AppointmentToolsTest
```

Expected: `AppointmentTools` is missing.

- [ ] **Step 3: Implement tools**

```java
@Component
public class AppointmentTools {
    private final AppointmentService appointmentService;

    public AppointmentTools(AppointmentService appointmentService) {
        this.appointmentService = appointmentService;
    }

    @Tool("查询可预约号源；不创建预约")
    public List<ScheduleView> querySchedules(Long departmentId, String date) {
        return appointmentService.queryBookableSchedules(departmentId, date);
    }

    @Tool("创建预约草案；只有患者看到草案并确认后才能提交")
    public AppointmentPreview createAppointmentDraft(Long scheduleId) {
        return appointmentService.preview(currentPatientId(), scheduleId);
    }

    @Tool("提交患者已经明确确认的预约；必须提供有效预览令牌和幂等键")
    public AppointmentView submitConfirmedAppointment(
            String previewToken,
            String idempotencyKey
    ) {
        if (previewToken == null || previewToken.isBlank()) {
            throw new IllegalArgumentException("缺少患者确认令牌");
        }
        return appointmentService.create(
            currentPatientId(), previewToken, idempotencyKey, TraceUtils.currentTraceId()
        );
    }

    @Tool("取消患者已经明确确认的预约；必须提供幂等键")
    public AppointmentView cancelConfirmedAppointment(
            Long appointmentId,
            String idempotencyKey
    ) {
        return appointmentService.cancel(
            currentPatientId(), appointmentId, idempotencyKey, TraceUtils.currentTraceId()
        );
    }

    private String currentPatientId() {
        return ((CurrentUser) SecurityContextHolder.getContext()
            .getAuthentication().getPrincipal()).id();
    }
}
```

`ChatService` constructor gains an `AppointmentTools` parameter after `HandoffTicketService`; update `ChatControllerTest` with one additional mocked argument. It builds a `ToolProvider` containing `HospitalQueryTools` and `AppointmentTools`, then passes it to `GroundedAnswerService.answer(question, departmentId, memoryId, toolProvider)`. Write tools still require a server-issued preview token; the model cannot mint one.

- [ ] **Step 4: Build schedule and draft components**

`SchedulePicker` loads schedules by department/date and emits the selected schedule. `AppointmentDraft` displays the complete preview and emits `confirm(previewToken, idempotencyKey)`. The confirm button stays disabled until the patient explicitly clicks it.

`ChatWorkspaceView` right panel shows triage first, then schedule selection, then the appointment draft.

- [ ] **Step 5: Run tests and build**

```bash
./mvnw test -Dtest=AppointmentToolsTest
cd ../frontend && npm test && npm run build
```

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/healbo/booking/AppointmentTools.java backend/src/main/java/com/healbo/conversation/ChatService.java frontend/src/components/booking frontend/src/views/ChatWorkspaceView.vue
git commit -m "feat: integrate confirmed booking tools with AI workspace"
```

---

### Task 6: Add concurrency, idempotency, and cross-store failure tests

**Files:**
- Create: `backend/src/test/java/com/healbo/booking/AppointmentConcurrencyIT.java`
- Create: `backend/src/test/java/com/healbo/booking/BookingFailureIT.java`

**Interfaces:**
- Consumes: real MySQL, Mongo test container, appointment service.
- Produces: proof that capacity, idempotency, ownership, and post-commit conversation failure behave correctly.

- [ ] **Step 1: Verify Testcontainers dependencies**

The foundation plan already adds `junit-jupiter`, `mysql`, and `mongodb` Testcontainers dependencies. Run:

```bash
cd backend && ./mvnw dependency:tree -Dincludes=org.testcontainers
```

Expected: `junit-jupiter`, `mysql`, and `mongodb` are present. Use MySQL 8.4 and Mongo 7.0 containers.

- [ ] **Step 2: Write the last-slot concurrency test**

```java
package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class AppointmentConcurrencyIT {
    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void mysql(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

    @Autowired AppointmentService appointments;
    @Autowired DoctorScheduleRepository schedules;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean BookingSafetyService bookingSafety;

    @BeforeEach
    void seedDoctor() {
        jdbc.update("INSERT INTO department (id, name, active) VALUES (1, '内科', TRUE)");
        jdbc.update("INSERT INTO doctor (id, department_id, name, active) VALUES (1, 1, '王医生', TRUE)");
    }

    @Test
    void onlyOnePatientCanBookLastSlot() throws Exception {
        DoctorSchedule schedule = schedules.save(DoctorSchedule.open(
            1L, java.time.LocalDate.now().plusDays(1),
            java.time.LocalTime.of(9, 0), java.time.LocalTime.of(10, 0), 1
        ));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Boolean> attempt = () -> {
            start.await();
            try {
                String token = appointments.preview("patient-" + Thread.currentThread().getId(), schedule.getId()).previewToken();
                appointments.create(
                    "patient-" + Thread.currentThread().getId(), token,
                    "key-" + Thread.currentThread().getId(), "trace"
                );
                return true;
            } catch (org.springframework.web.server.ResponseStatusException exception) {
                return false;
            }
        };
        Future<Boolean> first = pool.submit(attempt);
        Future<Boolean> second = pool.submit(attempt);
        start.countDown();
        int successes = (first.get() ? 1 : 0) + (second.get() ? 1 : 0);
        pool.shutdown();

        assertThat(successes).isEqualTo(1);
        assertThat(schedules.findById(schedule.getId()).orElseThrow().getBookedCount()).isEqualTo(1);
    }
}
```

Use a test factory or ReflectionTestUtils to create the schedule without bypassing production constructors in production code.

- [ ] **Step 3: Write idempotency and cancellation tests**

Assert:

- Two sequential creates with the same patient, token, and idempotency key return the same appointment ID.
- The same key with a different token returns 409.
- Two sequential cancellations with the same key release capacity once.
- Cancellation at or after the schedule start time returns 422.
- A different patient cannot read or cancel the appointment.

- [ ] **Step 4: Write the post-commit conversation-failure test**

Mock the conversation message writer to throw after `AppointmentService.create` returns. Assert:

- the appointment remains `CONFIRMED`.
- `bookedCount` remains incremented.
- the audit record exists.
- the API caller receives the successful appointment result.

- [ ] **Step 5: Run integration tests**

```bash
./mvnw verify -Dtest=AppointmentConcurrencyIT,BookingFailureIT,CancellationIdempotencyTest,AppointmentOwnershipTest
```

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add backend/src/test/java/com/healbo/booking
git commit -m "test: verify booking concurrency idempotency and failure isolation"
```

---

### Task 7: Add browser E2E and final acceptance smoke checks

**Files:**
- Create: `frontend/playwright.config.ts`
- Create: `frontend/tests/e2e/fixtures.ts`
- Create: `frontend/tests/e2e/booking.spec.ts`
- Modify: `infra/smoke-test.sh`

**Interfaces:**
- Consumes: running Docker Compose stack and seeded users.
- Produces: browser proof of the complete patient booking flow.

- [ ] **Step 1: Configure Playwright**

```ts
import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './tests/e2e',
  use: {
    baseURL: 'http://localhost:5173',
    headless: true
  },
  webServer: {
    command: 'docker compose -f infra/docker-compose.yml up -d --build',
    url: 'http://localhost:5173',
    reuseExistingServer: true,
    timeout: 120_000
  }
}
```

- [ ] **Step 2: Write the E2E test**

```ts
import { expect, test } from '@playwright/test'

test('patient can book and cancel an appointment', async ({ page }) => {
  await page.goto('/login')
  await page.getByLabel('用户名').fill('patient01')
  await page.getByLabel('密码').fill('Patient@123')
  await page.getByRole('button', { name: '登录' }).click()

  await page.goto('/chat')
  await page.getByPlaceholder('输入症状或就医问题').fill('我想预约风湿免疫科')
  await page.getByRole('button', { name: '发送' }).click()
  await expect(page.getByText('分诊建议')).toBeVisible()

  await page.getByRole('button', { name: '预约挂号' }).click()
  await page.getByRole('button', { name: '查询号源' }).click()
  await page.getByRole('button', { name: '选择' }).first().click()
  await expect(page.getByText('预约草案')).toBeVisible()
  await page.getByRole('button', { name: '确认并提交预约' }).click()
  await expect(page.getByText(/HB\d{8}/)).toBeVisible()

  await page.goto('/appointments')
  await expect(page.getByText('CONFIRMED')).toBeVisible()
  await page.getByRole('button', { name: '取消预约' }).click()
  await page.getByRole('button', { name: '确认取消' }).click()
  await expect(page.getByText('CANCELLED')).toBeVisible()
})
```

- [ ] **Step 3: Extend smoke checks**

Add API checks for:

- preview creation.
- confirmed appointment creation.
- duplicate idempotency key returning the same appointment number.
- cancellation.
- patient A receiving 403/404 for patient B's appointment.

- [ ] **Step 4: Run final verification**

```bash
cd backend && ./mvnw clean verify
cd ../frontend && npm test && npm run build && npm run test:e2e
docker compose -f infra/docker-compose.yml up -d --build
bash infra/smoke-test.sh
```

Expected: all backend tests, integration tests, frontend tests, production build, Playwright E2E, and smoke checks pass.

- [ ] **Step 5: Commit**

```bash
git add frontend/playwright.config.ts frontend/tests/e2e infra/smoke-test.sh
git commit -m "test: verify complete booking journey in browser"
```

---

## Booking Completion Criteria

- Admin can create future schedules with capacity.
- Patients can query only open, bookable slots.
- Preview does not reserve capacity.
- Confirmation creates exactly one appointment in a MySQL transaction.
- Concurrent requests for the last slot produce exactly one success.
- Duplicate idempotency keys cannot create duplicate appointments.
- Patients cannot read or cancel another patient's appointment.
- Cancellation before start time releases capacity exactly once.
- Model or conversation failures do not fabricate booking success.
- Browser E2E completes login, chat, triage, slot selection, confirmation, “My Appointments,” and cancellation.
- All foundation, AI, booking, integration, concurrency, permission, and E2E checks pass.
