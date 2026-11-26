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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Objects;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

@Entity
@Table(name = "doctor_schedule")
public class DoctorSchedule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "doctor_id", nullable = false)
    private Long doctorId;

    @Column(name = "work_date", nullable = false)
    private LocalDate workDate;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalTime endTime;

    @Column(nullable = false)
    private int capacity;

    @Column(name = "booked_count", nullable = false)
    private int bookedCount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ScheduleStatus status;

    @Version
    @Column(nullable = false)
    private long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DoctorSchedule() {}

    private DoctorSchedule(
            Long doctorId,
            LocalDate workDate,
            LocalTime startTime,
            LocalTime endTime,
            int capacity
    ) {
        this.doctorId = Objects.requireNonNull(doctorId, "doctorId");
        this.workDate = Objects.requireNonNull(workDate, "workDate");
        this.startTime = Objects.requireNonNull(startTime, "startTime");
        this.endTime = Objects.requireNonNull(endTime, "endTime");
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        if (!endTime.isAfter(startTime)) {
            throw new IllegalArgumentException("endTime must be after startTime");
        }
        this.capacity = capacity;
        this.bookedCount = 0;
        this.status = ScheduleStatus.OPEN;
    }

    public static DoctorSchedule open(
            Long doctorId,
            LocalDate workDate,
            LocalTime startTime,
            LocalTime endTime,
            int capacity
    ) {
        return new DoctorSchedule(doctorId, workDate, startTime, endTime, capacity);
    }

    public Long getId() { return id; }
    public Long getDoctorId() { return doctorId; }
    public LocalDate getWorkDate() { return workDate; }
    public LocalTime getStartTime() { return startTime; }
    public LocalTime getEndTime() { return endTime; }
    public int getCapacity() { return capacity; }
    public int getBookedCount() { return bookedCount; }
    public ScheduleStatus getStatus() { return status; }
    public long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public boolean isBookable(LocalDateTime now) {
        return LocalDateTime.of(workDate, startTime).isAfter(now)
            && status == ScheduleStatus.OPEN
            && bookedCount < capacity;
    }

    public void incrementBookedCount() {
        if (bookedCount >= capacity) {
            throw new IllegalStateException("Schedule capacity has been reached");
        }
        if (status != ScheduleStatus.OPEN) {
            throw new IllegalStateException("Schedule must be OPEN to book");
        }
        bookedCount++;
        if (bookedCount == capacity) {
            status = ScheduleStatus.FULL;
        }
    }

    public void decrementBookedCount() {
        if (bookedCount <= 0) {
            throw new IllegalStateException("bookedCount cannot be negative");
        }
        bookedCount--;
        if (status == ScheduleStatus.FULL) {
            status = ScheduleStatus.OPEN;
        }
    }

    public void close() {
        status = ScheduleStatus.CLOSED;
    }
}
