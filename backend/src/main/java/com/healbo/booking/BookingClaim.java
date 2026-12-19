package com.healbo.booking;

import com.healbo.common.HashUtils;
import com.healbo.common.JsonUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

record BookingClaim(String operation, String patient, String value) {
    String hash() {
        return HashUtils.sha256(operation + ":" + patient + ":" + value);
    }

    AppointmentView replay(IdempotencyRecord record) {
        boolean completed = "COMPLETED".equals(record.getStatus());
        boolean legacy = completed && record.getRequestHash().equals(HashUtils.sha256(patient + ":" + value));
        if (!legacy && !hash().equals(record.getRequestHash())) throw conflict();
        if (completed) {
            var result = JsonUtils.read(record.getResponseJson(), AppointmentView.class);
            if (legacy && ("CREATE".equals(operation) != (result.status() == AppointmentStatus.CONFIRMED))) {
                throw conflict();
            }
            return result;
        }
        if (!"PROCESSING".equals(record.getStatus())) throw conflict();
        return null;
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "幂等键内容不一致");
    }
}
