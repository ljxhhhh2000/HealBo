package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class TraceUtilsTest {
    @AfterEach
    void clearTrace() {
        MDC.remove("traceId");
    }

    @Test
    void reusesMdcTraceId() {
        MDC.put("traceId", "request-trace");

        assertThat(TraceUtils.currentTraceId()).isEqualTo("request-trace");
    }

    @Test
    void generatesUuidWhenMdcTraceIsMissingOrBlank() {
        MDC.remove("traceId");
        String generated = TraceUtils.currentTraceId();
        MDC.put("traceId", " ");

        assertThat(UUID.fromString(generated)).isNotNull();
        assertThat(UUID.fromString(TraceUtils.currentTraceId())).isNotNull();
    }
}
