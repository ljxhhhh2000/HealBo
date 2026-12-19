package com.healbo.booking;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface EmergencyHoldRepository extends JpaRepository<EmergencyHold, String> {
    Optional<EmergencyHold> findByPatientId(String patientId);

    // A scalar locking read sees the latest committed state even when the
    // persistence context already contains an older EmergencyHold.
    @Query(value = "SELECT state FROM emergency_hold WHERE patient_id = :id FOR UPDATE", nativeQuery = true)
    Optional<String> lockState(@Param("id") String patientId);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update EmergencyHold hold set hold.state = com.healbo.booking.EmergencyHoldState.ACTIVE, "
        + "hold.reason = :reason, hold.heldAt = :heldAt, hold.clearedAt = null, "
        + "hold.clearanceReason = null, hold.version = hold.version + 1 "
        + "where hold.patientId = :patientId")
    int reactivateIfPresent(@Param("patientId") String patientId, @Param("reason") String reason,
        @Param("heldAt") Instant heldAt);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update EmergencyHold hold set hold.state = com.healbo.booking.EmergencyHoldState.CLEARED, "
        + "hold.clearedAt = :clearedAt, hold.clearanceReason = 'SAFE_TRIAGE_CONFIRMED', "
        + "hold.version = hold.version + 1 where hold.patientId = :patientId "
        + "and hold.state = com.healbo.booking.EmergencyHoldState.ACTIVE "
        + "and hold.heldAt <= :safeTriageStartedAt")
    int clearIfEarlier(@Param("patientId") String patientId,
        @Param("safeTriageStartedAt") Instant safeTriageStartedAt,
        @Param("clearedAt") Instant clearedAt);
}
