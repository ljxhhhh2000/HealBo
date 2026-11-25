package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class ModelCallLoggerTest {
    @Test
    void logsTraceAndOutcomeWithoutPromptResponseOrDirectUserIdentifier(CapturedOutput output) {
        new ModelCallLogger().log("patient-private-id", "trace-1", "CHAT", 12, true, 2);

        assertThat(output).contains("traceId=trace-1", "operation=CHAT", "latencyMs=12", "outcome=SUCCESS");
        assertThat(output).doesNotContain("patient-private-id", "raw question", "raw answer");
    }
}
