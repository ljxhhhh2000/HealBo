package com.healbo.booking;

import java.time.Instant;

public record PreviewTokenPayload(
    String patientId,
    Long scheduleId,
    Instant expiresAt
) {}
