package com.healbo.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;

@Entity
@Table(name = "appointment")
public class Appointment {
    private static final DateTimeFormatter APPOINTMENT_DATE =
        DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "appointment_no", nullable = false, length = 40)
    private String appointmentNo;

    @Column(name = "patient_id", nullable = false, length = 100)
    private String patientId;

    @Column(name = "schedule_id", nullable = false)
    private Long scheduleId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AppointmentStatus status;

    @Column(name = "active_booking_key", length = 200)
    private String activeBookingKey;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected Appointment() {}

    private Appointment(
            String appointmentNo,
            String patientId,
            Long scheduleId,
            AppointmentStatus status,
            String activeBookingKey
    ) {
        this.appointmentNo = requireText(appointmentNo, "appointmentNo");
        this.patientId = requireText(patientId, "patientId");
        this.scheduleId = Objects.requireNonNull(scheduleId, "scheduleId");
        this.status = Objects.requireNonNull(status, "status");
        validateActiveState(status, activeBookingKey, null);
        this.activeBookingKey = activeBookingKey;
    }

    private Appointment(String patientId, DoctorSchedule schedule, String activeBookingKey) {
        this(
            "HB" + APPOINTMENT_DATE.format(Instant.now())
                + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT),
            patientId,
            schedule.getId(),
            AppointmentStatus.CONFIRMED,
            activeBookingKey
        );
        if (!activeBookingKey.equals(patientId + ":" + schedule.getId())) {
            throw new IllegalArgumentException("activeBookingKey must bind the patient and schedule");
        }
    }

    public static Appointment confirmed(
            String patientId, DoctorSchedule schedule, String activeBookingKey
    ) {
        Objects.requireNonNull(schedule, "schedule");
        if (schedule.getId() == null) {
            throw new IllegalArgumentException("schedule must be persisted before booking");
        }
        return new Appointment(patientId, schedule, activeBookingKey);
    }

    @Column(name = "doctor_name", length = 100)
    private String doctorName;
    @Column(name = "doctor_title", length = 100)
    private String doctorTitle;
    @Column(name = "department_name", length = 100)
    private String departmentName;

    void rememberProvider(ScheduleView view) {
        doctorName = view.doctorName();
        doctorTitle = view.doctorTitle();
        departmentName = view.departmentName();
    }

    ScheduleView scheduleView(DoctorSchedule schedule) {
        return ScheduleView.from(schedule).withProvider(doctorName, doctorTitle, departmentName);
    }

    public Long getId() { return id; }
    public String getAppointmentNo() { return appointmentNo; }
    public String getPatientId() { return patientId; }
    public Long getScheduleId() { return scheduleId; }
    public AppointmentStatus getStatus() { return status; }
    public String getActiveBookingKey() { return activeBookingKey; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public long getVersion() { return version; }

    public void cancel(Instant cancelledAt) {
        if (status == AppointmentStatus.CANCELLED) {
            throw new IllegalStateException("Appointment is already cancelled");
        }
        this.status = AppointmentStatus.CANCELLED;
        this.activeBookingKey = null;
        this.cancelledAt = Objects.requireNonNull(cancelledAt, "cancelledAt");
    }

    private static void validateActiveState(
            AppointmentStatus status, String activeBookingKey, Instant cancelledAt
    ) {
        if (status == AppointmentStatus.CONFIRMED) {
            requireText(activeBookingKey, "activeBookingKey");
            if (cancelledAt != null) {
                throw new IllegalArgumentException("Confirmed appointment cannot have cancelledAt");
            }
        } else if (status == AppointmentStatus.CANCELLED) {
            if (activeBookingKey != null || cancelledAt == null) {
                throw new IllegalArgumentException("Cancelled appointment must clear activeBookingKey");
            }
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
