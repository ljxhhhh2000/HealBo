package com.healbo.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

@Entity
@Table(name = "emergency_hold")
public class EmergencyHold {
    private static final Set<String> HOLD_REASONS = Set.of("DETERMINISTIC_RULE", "MODEL_FLAG");
    private static final String CLEARANCE_REASON = "SAFE_TRIAGE_CONFIRMED";

    @Id
    @Column(name = "patient_id", nullable = false, length = 100)
    private String patientId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EmergencyHoldState state;

    @Column(nullable = false, length = 40)
    private String reason;

    @Column(name = "held_at", nullable = false)
    private Instant heldAt;

    @Column(name = "cleared_at")
    private Instant clearedAt;

    @Column(name = "clearance_reason", length = 40)
    private String clearanceReason;

    @Version
    @Column(nullable = false)
    private long version;

    protected EmergencyHold() {}

    private EmergencyHold(String patientId, String reason, Instant heldAt) {
        this.patientId = requireText(patientId, "patientId");
        if (!HOLD_REASONS.contains(reason)) {
            throw new IllegalArgumentException("Unsupported emergency hold reason");
        }
        this.reason = reason;
        this.heldAt = Objects.requireNonNull(heldAt, "heldAt");
        this.state = EmergencyHoldState.ACTIVE;
    }

    public static EmergencyHold active(String patientId, String reason, Instant heldAt) {
        return new EmergencyHold(patientId, reason, heldAt);
    }

    public void clear(Instant clearedAt) {
        if (state != EmergencyHoldState.ACTIVE) {
            return;
        }
        this.state = EmergencyHoldState.CLEARED;
        this.clearedAt = Objects.requireNonNull(clearedAt, "clearedAt");
        this.clearanceReason = CLEARANCE_REASON;
    }


    public String getPatientId() { return patientId; }
    public EmergencyHoldState getState() { return state; }
    public String getReason() { return reason; }
    public Instant getHeldAt() { return heldAt; }
    public Instant getClearedAt() { return clearedAt; }
    public String getClearanceReason() { return clearanceReason; }
    public long getVersion() { return version; }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
