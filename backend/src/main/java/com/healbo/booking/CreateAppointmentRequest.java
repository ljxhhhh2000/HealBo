package com.healbo.booking;

import jakarta.validation.constraints.NotBlank;

public record CreateAppointmentRequest(@NotBlank String previewToken) {}
