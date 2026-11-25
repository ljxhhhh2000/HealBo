package com.healbo.ai;

import java.util.UUID;
import org.slf4j.MDC;

public final class TraceUtils {
    private static final String TRACE_ID = "traceId";

    private TraceUtils() {}

    public static String currentTraceId() {
        String traceId = MDC.get(TRACE_ID);
        return traceId == null || traceId.isBlank() ? UUID.randomUUID().toString() : traceId;
    }
}
