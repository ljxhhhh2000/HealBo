package com.healbo.booking;

import java.time.Instant;

public record AppointmentDraftView(
    Long scheduleId,
    ScheduleView schedule,
    String patientId,
    Instant expiresAt
) {
    public static AppointmentDraftView from(AppointmentPreview preview) {
        return new AppointmentDraftView(
            preview.scheduleId(), preview.schedule(), preview.patientId(), preview.expiresAt());
    }
}
