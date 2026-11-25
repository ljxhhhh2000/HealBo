package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class ModelCallLoggerTest {
    @Test
    void logsTraceModelAndOutcomeWithoutPromptResponseOrDirectUserIdentifier(CapturedOutput output) {
        new ModelCallLogger().log("patient-private-id", "trace-1", "CHAT", "offline-model",
            "healbo-grounded-v1", 12, true, 2, 34);

        assertThat(output).contains("event=model_call", "traceId=trace-1", "operation=CHAT",
            "modelName=offline-model", "promptVersion=healbo-grounded-v1", "latencyMs=12",
            "sourceCount=2", "tokenUsage=34", "outcome=SUCCESS");
        assertThat(output).doesNotContain("patient-private-id", "raw question", "raw answer");
        assertThat(output).doesNotContain("apiKey", "api-key", "secret");
    }

    @Test
    void requestLogIsClearlyTypedAndDoesNotDuplicateModelCallCounts(CapturedOutput output) {
        new ModelCallLogger().logRequest("patient-private-id", "trace-2", "CHAT", 8, "SUCCESS");

        assertThat(output).contains("event=chat_request", "traceId=trace-2", "outcome=SUCCESS");
        assertThat(output).doesNotContain("event=model_call", "sourceCount=", "patient-private-id");
    }

    @Test
    void countsOnlyModelOperationsAndCanResetBetweenEvaluationCases(CapturedOutput output) {
        ModelCallLogger logger = new ModelCallLogger();

        logger.logRequest("patient-private-id", "trace-1", "CHAT", 8, "SUCCESS");
        logger.log("patient-private-id", "trace-1", "CHAT", "offline-model", "v1", 8, true, 1, null);
        logger.log("patient-private-id", "trace-2", "TRIAGE", "offline-model", "v1", 9, false, 0, null);

        assertThat(logger.operationCounts()).containsEntry("CHAT", 1L).containsEntry("TRIAGE", 1L)
            .doesNotContainKey("REQUEST");
        assertThat(output).doesNotContain("patient-private-id");

        logger.resetOperationCounts();

        assertThat(logger.operationCounts()).isEmpty();
    }

    @Test
    void hashesUserIdAndNeutralizesLogFieldInjection(CapturedOutput output) {
        new ModelCallLogger().log("patient-private-id", "trace\nraw question", "CHAT",
            "model\nraw answer", "v1", 1, false, 0, null);

        assertThat(output).doesNotContain("patient-private-id", "raw question", "raw answer");
        assertThat(output).contains("userIdHash=", "traceId=trace_raw_question", "modelName=model_raw_answer");
    }
}
