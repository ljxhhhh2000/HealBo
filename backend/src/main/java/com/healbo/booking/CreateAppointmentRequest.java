package com.healbo.booking;

import jakarta.validation.constraints.NotBlank;

public record CreateAppointmentRequest(@NotBlank String previewToken, @jakarta.validation.constraints.Size(max = 64) String conversationId) {
    public CreateAppointmentRequest(String previewToken) { this(previewToken, null); }
}
