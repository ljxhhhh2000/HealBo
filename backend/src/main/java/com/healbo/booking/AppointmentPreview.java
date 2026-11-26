package com.healbo.booking;

import java.time.Instant;

public record AppointmentPreview(
    Long scheduleId,
    ScheduleView schedule,
    String patientId,
    String previewToken,
    Instant expiresAt
) {}
