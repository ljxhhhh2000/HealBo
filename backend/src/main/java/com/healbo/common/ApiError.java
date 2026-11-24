package com.healbo.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(
        String code,
        String message,
        String traceId,
        Instant timestamp,
        Map<String, String> fieldErrors
) {
    public ApiError(String code, String message, String traceId, Instant timestamp) {
        this(code, message, traceId, timestamp, null);
    }

    public ApiError {
        if (fieldErrors != null) {
            fieldErrors = Map.copyOf(fieldErrors);
        }
    }
}
